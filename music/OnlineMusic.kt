package com.github.tvbox.osc.mobile.ext.music

import okhttp3.*
import okio.ByteString.Companion.decodeHex
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

internal data class OnlineList(val id: Long, val name: String, val count: Int, val cover: String,
    val platform: String = "wy", val chart: Boolean = false, val entity: String = "")

private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
internal fun artwork(raw: String): String {
    val url = raw.replaceFirst("http://", "https://")
    return url.takeIf { Regex("""https://[a-zA-Z0-9.-]+/.*""").matches(it) }.orEmpty()
}

internal fun onlineRows(tracks: List<Song>, saved: List<Song>): List<Song> {
    val library = saved.associateBy { it.url }
    return tracks.map { song -> library[song.url]?.let { song.copy(favorite = it.favorite, played = it.played) } ?: song }
}

internal fun catalogSongs(json: JSONObject): List<Song> {
    val root = json.optJSONObject("playlist") ?: json.optJSONObject("result") ?: json
    val rows = root.optJSONArray("songs") ?: root.optJSONArray("tracks") ?: return emptyList()
    return rows.objects().mapNotNull { track ->
        val id = track.optLong("id")
        val title = track.optString("name")
        if (id <= 0 || title.isBlank()) return@mapNotNull null
        val album = track.optJSONObject("album") ?: track.optJSONObject("al")
        val artists = track.optJSONArray("artists") ?: track.optJSONArray("ar")
        val artist = artists?.objects()?.joinToString(" / ") { it.optString("name") }.orEmpty()
        Song("lx:wy:$id", title, artist, album?.optString("name").orEmpty(),
            artwork(album?.optString("picUrl").orEmpty()), track.optInt("duration", track.optInt("dt")),
            albumId = album?.optLong("id")?.takeIf { it > 0 }?.toString().orEmpty())
    }.distinctBy { it.url }
}

internal fun catalogLists(json: JSONObject): List<OnlineList> {
    val root = json.optJSONObject("result") ?: json
    val rows = root.optJSONArray("list") ?: root.optJSONArray("playlists") ?: return emptyList()
    return rows.objects().mapNotNull {
        val id = it.optLong("id")
        val name = it.optString("name")
        if (id <= 0 || name.isBlank()) null else OnlineList(id, name, it.optInt("trackCount"), artwork(it.optString("coverImgUrl")))
    }.distinctBy { it.id }
}

internal fun lxInput(song: Song): JSONObject {
    val platform = requireNotNull(song.platform)
    val id = song.url.substringAfterLast(':')
    val seconds = song.duration.coerceAtLeast(0) / 1000
    val interval = if (seconds == 0) "" else String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    val info = JSONObject().put("songmid", id).put("id", id).put("source", platform)
        .put("name", song.title).put("singer", song.artist).put("albumName", song.album).put("img", song.cover)
        .put("albumId", song.albumId).put("duration", seconds).put("interval", interval)
    song.identifiers.filterKeys { it in setOf("hash", "songId", "strMediaMid", "albumMid", "copyrightId") }
        .forEach { (key, value) -> info.put(key, value) }
    return JSONObject().put("source", platform).put("musicInfo", info)
}

internal fun publicAddress(ip: InetAddress): Boolean {
    if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isSiteLocalAddress ||
        ip.isLinkLocalAddress || ip.isMulticastAddress) return false
    val bytes = ip.address
    val first = bytes[0].toInt() and 255
    val second = bytes[1].toInt() and 255
    return if (bytes.size == 16) first in 32..63 && !(first == 32 && second == 2)
    else first in 1..223 && !(first == 100 && second in 64..127) &&
        !(first == 198 && second in 18..19) && !(first == 192 && second == 0)
}

// A device VPN may synthesize benchmark-range DNS answers. Require a named
// HTTPS origin with normal hostname verification, never an IP literal.
internal fun allowedLookup(host: String, address: InetAddress): Boolean {
    if (publicAddress(address)) return true
    val bytes = address.address
    return bytes.size == 4 && (bytes[0].toInt() and 255) == 198 &&
        (bytes[1].toInt() and 255) in 18..19 &&
        host.matches(Regex("""[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}"""))
}

internal fun lxEndpoint(url: String): String {
    if (url.length !in 1..8192) throw MusicRequestError("请求地址为空或过长")
    val uri = try {
        onlineAddress(URI(""), url)
    } catch (_: IllegalArgumentException) {
        throw MusicRequestError("HTTPS 地址无效或包含用户信息")
    }
    if (uri.port != -1 && uri.port != 443) throw MusicRequestError("HTTPS 端口不受支持")
    return uri.toASCIIString()
}

// No shared cookies, redirects or ambient app credentials for script requests.
private val client by lazy {
    OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
        .dns { host -> Dns.SYSTEM.lookup(host).also { addresses ->
            if (addresses.isEmpty() || !addresses.all { allowedLookup(host, it) }) throw java.net.UnknownHostException()
        } }.readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(16, TimeUnit.SECONDS).build()
}

internal fun Song.downloadAddress(): String? {
    if (url.startsWith("https://", true)) return url
    val raw = identifiers["entity"] ?: return null
    return runCatching { JSONObject(raw).optString("downloadUrl") }.getOrNull()?.takeIf { it.startsWith("https://", true) }
}

internal fun Song.availableTiers(): List<String> {
    val data = identifiers["entity"]?.let { runCatching { JSONObject(it).optJSONObject("qualities") }.getOrNull() }
        ?: return emptyList()
    return qualityLabels.keys.filter { !data.isNull(it) || (it == "flac24bit" && !data.isNull("hires")) }
}

internal fun Song.allowsDownload(tier: String): Boolean {
    val entity = identifiers["entity"]?.let { runCatching { JSONObject(it) }.getOrNull() ?: return false } ?: return true
    val tiers = entity.optJSONObject("qualities")
    val entry = tiers?.optJSONObject(tier) ?: if (tier == "flac24bit") tiers?.optJSONObject("hires") else null
    return listOfNotNull(entity, entry).all { it.optBoolean("downloadable", true) && it.optBoolean("canDownload", true) }
}

internal fun Song.checkDownloadAllowed(tier: String) {
    if (!allowsDownload(tier)) throw MusicResponseError("来源未允许下载此歌曲或音质")
}

// A resolved URL can be signed and short-lived. Never store it in the song or history.
internal class AudioSave(val song: Song, val address: String, val name: String)

internal fun downloadTierMismatch(tier: String, returned: String, detected: String?) =
    tier.isNotEmpty() && (returned != tier || detected?.let(::actualTier)?.let { it != tier } == true)

internal fun resolvedSave(song: Song, url: String, tier: String, returned: String, detected: String?): AudioSave {
    song.checkDownloadAllowed(tier)
    if (downloadTierMismatch(tier, returned, detected))
        throw MusicResponseError("来源未提供所选音质，请换一个档位")
    val address = runCatching { lxEndpoint(url) }.getOrNull()
        ?: throw MusicResponseError("未返回可用的 HTTPS 音频地址")
    val path = URI(address).path.orEmpty()
    val suffix = path.substringAfterLast('.', "").lowercase()
    val ext = when (suffix) {
        "mp3", "flac", "m4a", "ogg", "opus", "aac", "wav", "alac", "ape" -> suffix
        "m3u8", "mpd", "html", "json" -> throw MusicResponseError("来源没有返回可保存的单个音频文件")
        else -> ""
    }
    val base = audioFileBase(song)
    val label = tierBadge(tier.ifEmpty { returned })
    return AudioSave(song, address, base + (if (label.isEmpty()) "" else " - $label") +
        (if (ext.isEmpty()) "" else ".$ext"))
}

internal fun downloadName(song: Song, is64: Boolean): String? {
    if (!is64) return null
    val address = song.downloadAddress() ?: return null
    val path = runCatching { URI(lxEndpoint(address)).path }.getOrNull() ?: return null
    val ext = path.substringAfterLast('.', "").lowercase()
    if (ext !in setOf("mp3", "flac", "m4a", "ogg", "opus", "aac", "wav")) return null
    return "${audioFileBase(song)}.$ext"
}

private fun audioFileBase(song: Song) = song.title.map { if (it < ' ' || it in "/\\:*?\"<>|") '_' else it }
        .joinToString("").trim(' ', '.').take(60).ifBlank { "音乐" }

internal fun saveAudio(input: java.io.InputStream, length: Long, output: java.io.OutputStream, progress: (Int) -> Unit = {}) {
    val limit = 512L * 1024 * 1024
    if (length > limit) throw MusicResponseError("文件超过 512 MB")
    val buffer = ByteArray(32768)
    var size = 0L
    var percent = -1
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        if (size > limit) throw MusicResponseError("文件超过 512 MB")
        output.write(buffer, 0, count)
        if (length > 0) {
            val current = (size * 100 / length).toInt()
            if (current != percent) { percent = current; progress(current) }
        }
    }
    if (size == 0L || length >= 0 && size != length) throw MusicResponseError("音频为空或下载不完整")
}

internal fun emptyDownloadTarget(context: android.content.Context, target: android.net.Uri): Boolean = try {
    context.contentResolver.query(target, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use {
        it.moveToFirst() && !it.isNull(0) && it.getLong(0) == 0L
    } == true
} catch (_: RuntimeException) {
    false
}

internal fun cleanupDownload(createdEmpty: Boolean, complete: Boolean, remove: () -> Boolean): Boolean {
    if (!createdEmpty || complete) return false
    return try { remove() } catch (_: Exception) { false }
}

internal fun downloadAudio(context: android.content.Context, url: String, target: android.net.Uri, onCall: (Call) -> Unit, progress: (Int) -> Unit) {
    val request = Request.Builder().url(lxEndpoint(url)).build()
    val call = client.newCall(request)
    onCall(call)
    call.timeout().timeout(10, TimeUnit.MINUTES)
    call.execute().use { response ->
        if (response.code() != 200) throw MusicResponseError("下载失败，HTTP ${response.code()}")
        val body = response.body() ?: throw MusicResponseError("下载内容为空")
        if (body.contentType()?.type() != "audio") throw MusicResponseError("链接未返回音频文件")
        val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException()
        output.use { saveAudio(body.byteStream(), body.contentLength(), it, progress) }
    }
}

internal fun scriptEndpoint(raw: String): String =
    lxEndpoint(if (raw.startsWith("http://", true)) "https://" + raw.drop(7) else raw)

internal class MusicRequestError(val reason: String) : IllegalArgumentException()

internal class MusicResponseError(val reason: String) : IOException()

internal fun networkReason(error: Exception): String = when (error) {
    is MusicResponseError -> error.reason
    is MusicRequestError -> error.reason
    is SourceHttpError -> "HTTP ${error.status}"
    is javax.net.ssl.SSLPeerUnverifiedException -> "服务器证书与域名不匹配"
    is javax.net.ssl.SSLHandshakeException -> if (error.cause is java.security.cert.CertificateException)
        "服务器证书校验失败" else "安全连接握手失败"
    is javax.net.ssl.SSLProtocolException -> "安全连接协议错误"
    is javax.net.ssl.SSLException -> "安全连接失败"
    is java.net.UnknownHostException -> "域名解析失败或地址受限"
    is java.net.SocketTimeoutException -> "连接超时"
    is java.io.InterruptedIOException -> "请求超时或中断"
    is java.net.ConnectException -> "无法连接服务器"
    is java.net.NoRouteToHostException -> "网络不可达"
    is java.net.SocketException, is java.io.EOFException -> "连接中断"
    is java.net.ProtocolException -> "服务器响应格式异常"
    is IllegalArgumentException -> "请求地址或格式受限"
    else -> when (error.javaClass.simpleName) {
        "StreamResetException" -> "服务器重置了请求"
        "ConnectionShutdownException" -> "服务器关闭了连接"
        else -> "网络请求失败"
    }
}

internal fun transientStatus(status: Int): Boolean =
    status == 408 || status == 502 || status == 503 || status == 504

// Retry at most once and only for reads. delay also checks cancellation on a source change.
internal suspend fun <T> musicRead(get: Boolean, retryResponse: (T) -> Boolean, request: () -> T): T {
    try {
        val result = request()
        if (!get || !retryResponse(result)) return result
    } catch (e: IOException) {
        val transient = e is java.net.SocketException || e is java.io.EOFException ||
            e is java.net.SocketTimeoutException || (e is java.io.InterruptedIOException && e.message == "timeout") ||
            e.javaClass.simpleName == "StreamResetException" || e.javaClass.simpleName == "ConnectionShutdownException"
        if (!get || !transient || Thread.currentThread().isInterrupted) throw e
    }
    kotlinx.coroutines.delay(400)
    return request()
}

private data class Reply(val status: Int, val text: String, val headers: JSONObject)

private fun fetch(request: Request, max: Int, binary: Boolean = false): Reply =
    client.newCall(request).execute().use { response ->
        val body = response.body() ?: throw MusicResponseError("服务器未返回内容")
        val type = body.contentType()?.type()
        if (type == "audio" || type == "video") throw MusicResponseError("接口返回了媒体文件，预期为解析数据")
        if (body.contentLength() > max) throw MusicResponseError("响应数据过大")
        val source = body.source()
        if (source.request(max.toLong() + 1)) throw MusicResponseError("响应数据过大")
        val headers = JSONObject()
        response.headers().names().filterNot { it.equals("Set-Cookie", true) }.forEach {
            headers.put(it.lowercase(), response.header(it))
        }
        val text = if (binary) source.readByteString().hex() else source.readUtf8()
        Reply(response.code(), text, headers)
    }

private fun catalogReply(request: Request): Reply {
    val reply = fetch(request, 8 * 1024 * 1024)
    val delay = retryDelaySeconds(JSONObject().put("statusCode", reply.status)
        .put("headers", reply.headers).put("body", reply.text))
    if (delay > 0) throw SourceLimited(delay)
    return reply
}

internal fun metadata(request: Request): JSONObject {
    val reply = catalogReply(request)
    if (reply.status != 200) throw SourceHttpError(reply.status)
    return JSONObject(reply.text)
}

internal object OnlineCatalog {
    private fun get(path: String): JSONObject {
        val (code, text) = catalogReply(Request.Builder().url("https://music.163.com/api/$path").build())
        if (code != 200) throw SourceHttpError(code)
        return JSONObject(text).also { if (it.optInt("code", 200) != 200) throw IOException() }
    }
    fun charts() = catalogLists(get("toplist"))
    fun playlists() = catalogLists(get("playlist/list?order=hot&limit=36&offset=0"))
    fun songs(id: Long) = catalogSongs(get("playlist/detail?id=$id"))
    fun search(text: String) = catalogSongs(get("search/get?s=${URLEncoder.encode(text, "UTF-8")}&type=1&limit=50&offset=0"))
    fun searchLists(text: String) = catalogLists(get("search/get?s=${URLEncoder.encode(text, "UTF-8")}&type=1000&limit=36&offset=0"))
}

internal fun checkedPlaybackUrl(raw: String): String {
    val url = scriptEndpoint(raw)
    client.dns().lookup(URI(url).host)
    return url
}

internal fun lxRequest(message: JSONObject, probe: Boolean = false): Request {
    val address = message.getString("url")
    val raw = if (probe) try {
        scriptEndpoint(address)
    } catch (_: IllegalArgumentException) {
        throw MusicRequestError("音频探测地址格式或端口不受支持")
    } else address
    if (raw.length !in 1..8192) throw MusicRequestError("请求地址为空或过长")
    val cleartext = raw.startsWith("http://", true)
    val request = Request.Builder().url(if (cleartext) raw else lxEndpoint(raw))
    val opts = message.optJSONObject("options") ?: JSONObject()
    val headers = opts.optJSONObject("headers") ?: JSONObject()
    // Some LX providers declare separate HTTP bootstrap and HTTPS API services.
    // Never downgrade HTTPS or forward credentials to a cleartext endpoint.
    if (cleartext) {
        val uri = try { URI(raw) } catch (_: java.net.URISyntaxException) {
            throw MusicRequestError("HTTP 地址格式无效")
        }
        if (uri.host == null || uri.userInfo != null) throw MusicRequestError("HTTP 地址无效或包含用户信息")
        if (uri.port != -1 && uri.port != 80) throw MusicRequestError("HTTP 端口不受支持")
        if (!opts.optString("method", "GET").equals("GET", true)) throw MusicRequestError("明文 HTTP 只允许 GET 请求")
        if ((!opts.isNull("body") && opts.opt("body") != "") || opts.has("form") || opts.has("formData"))
            throw MusicRequestError("明文 HTTP 不允许携带请求体")
        val keys = request.build().url().queryParameterNames()
        if (keys.any { it.contains(Regex("(?i)token|authorization|password|cookie|api[_-]?key|secret")) })
            throw MusicRequestError("明文 HTTP 不允许携带敏感参数")
    }
    for (key in headers.keys()) {
        // Leave compression negotiation to OkHttp. Neither hint needs to be forwarded.
        if (key.equals("Accept-Encoding", true) || key.equals("Accept-Language", true)) continue
        if (cleartext && key.lowercase() !in setOf("user-agent", "accept", "content-type", "origin", "referer"))
            throw MusicRequestError("明文 HTTP 请求头受限")
        // Only forward metadata supplied by the script. Never read identifiers from the device.
        val metadata = !cleartext && key.lowercase() in setOf("uiversion", "deviceid", "timestamp", "sign", "channel")
        if (metadata || key.lowercase() in setOf("accept", "content-type", "user-agent", "referer", "origin", "authorization") ||
            key.startsWith("x-", true)) {
            try { request.header(key, headers.getString(key)) } catch (_: IllegalArgumentException) {
                throw MusicRequestError("请求头格式无效")
            }
        }
    }
    when (opts.optString("method", "GET").uppercase()) {
        "GET" -> Unit
        "POST" -> {
            val form = opts.optJSONObject("form")
            if (form != null) {
                val builder = FormBody.Builder()
                for (key in form.keys()) builder.add(key, form.optString(key))
                request.post(builder.build())
            } else {
                val content = opts.optString("body", "")
                val mime = headers.optString("Content-Type", headers.optString("content-type", "application/json"))
                request.post(RequestBody.create(MediaType.parse(mime), content))
            }
        }
        else -> throw MusicRequestError("请求方式不受支持")
    }
    return request.build()
}

internal suspend fun providerDownload(url: String): String {
    val request = Request.Builder().url(lxEndpoint(url)).build()
    val reply = musicRead(true, { transientStatus(it.status) && !it.headers.has("retry-after") }) {
        fetch(request, 1024 * 1024)
    }
    if (reply.status != 200) throw SourceHttpError(reply.status)
    return reply.text.removePrefix("\uFEFF")
}

internal fun providerProbe(message: JSONObject, playback: Boolean): Request? {
    if (!playback || !message.optBoolean("binary")) return null
    val options = message.optJSONObject("options") ?: return null
    val headers = options.optJSONObject("headers") ?: return null
    val range = headers.keys().asSequence().firstOrNull { it.equals("range", true) } ?: return null
    if (headers.optString(range) != "bytes=0-1023") throw MusicRequestError("音频探测范围不受支持")
    if (!options.optString("method", "GET").equals("GET", true)) throw MusicRequestError("音频探测仅支持 GET 请求")
    val request = lxRequest(message, probe = true)
    require(request.isHttps)
    return request.newBuilder().header("Range", "bytes=0-1023").header("Accept-Encoding", "identity").build()
}

internal fun probeBytes(source: okio.BufferedSource): okio.ByteString {
    val out = okio.Buffer()
    while (out.size < 1024L && source.read(out, 1024L - out.size) > 0) Unit
    return out.readByteString()
}

internal fun providerRequest(message: JSONObject, playback: Boolean): JSONObject {
    // Some plugins check the file signature before returning a playable URL.
    val probe = providerProbe(message, playback)
    if (probe != null) return client.newCall(probe).execute().use { response ->
        val data = if (response.isSuccessful) probeBytes(requireNotNull(response.body()).source()) else okio.ByteString.EMPTY
        val headers = JSONObject()
        response.header("Retry-After")?.let { headers.put("retry-after", it) }
        JSONObject().put("statusCode", response.code()).put("body", data.hex()).put("headers", headers)
            .put("probeQuality", flacHeaderQuality(data.toByteArray()))
    }
    val request = lxRequest(message)
    val (code, text, headers) = fetch(request, 2 * 1024 * 1024, message.optBoolean("binary"))
    val reply = JSONObject().put("statusCode", code).put("body", text).put("headers", headers)
    if (message.optBoolean("binary")) inflateMetadata(text)?.let { (skip, plain) ->
        reply.put("skip", skip).put("plain", plain)
    }
    return reply
}

// The worker needs synchronous zlib decoding. Some catalogues prefix their stream with five bytes.
internal fun inflateMetadata(hex: String): Pair<Int, String>? {
    val data = hex.decodeHex().toByteArray()
    for (offset in listOf(0, 5)) {
        if (data.size < offset + 6 || data[offset].toInt() != 0x78) continue
        val inflater = java.util.zip.Inflater()
        try {
            inflater.setInput(data, offset, data.size - offset)
            val out = okio.Buffer()
            val chunk = ByteArray(8192)
            while (!inflater.finished()) {
                val count = inflater.inflate(chunk)
                if (count == 0 || out.size + count > 1024 * 1024) break
                out.write(chunk, 0, count)
            }
            if (inflater.finished() && inflater.bytesWritten == out.size) return offset to out.readByteString().hex()
        } catch (_: java.util.zip.DataFormatException) {
            // Binary responses can also be uncompressed.
            continue
        } finally {
            inflater.end()
        }
    }
    return null
}

internal fun scriptRequest(message: JSONObject): JSONObject {
    val (code, text, responseHeaders) = fetch(lxRequest(message), 512 * 1024)
    return JSONObject().put("statusCode", code).put("body", text).put("headers", responseHeaders)
}
