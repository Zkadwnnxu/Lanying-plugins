package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

internal data class SubscriptionEntry(val name: String, val url: String, val version: String)

internal fun subscriptionLink(url: String) = runCatching {
    URI(url.trim()).path.orEmpty().substringAfterLast('/').equals("subscription.json", true)
}.getOrDefault(false)

internal fun subscriptionEntries(text: String): List<SubscriptionEntry> {
    val rows = JSONObject(text).optJSONArray("plugins") ?: throw IllegalArgumentException("缺少 plugins")
    require(rows.length() in 1..24)
    return List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val address = lxEndpoint(scriptDownloadLink(row.getString("url")))
        val name = row.getString("name").trim()
        require(name.length in 1..48)
        SubscriptionEntry(name, address, row.optString("version").take(32))
    }.distinctBy { it.url }
}

internal fun scriptKey(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    .joinToString("") { "%02x".format(it) }

internal fun providerKey(text: String) = scriptKey(text).take(16)

internal fun playbackLabel(platform: String, sources: List<MusicSource>): String? =
    if (platform.startsWith("mf")) sources.firstOrNull { it.script?.active == platform }?.name?.takeIf { it.isNotBlank() }
    else platformLabel(platform)

internal val MusicSource.provider get() = script?.active?.matches(Regex("mf[0-9a-f]{16}")) == true

internal fun providerModule(text: String) =
    Regex("""\bmodule\s*\.\s*exports\b|\bexports\s*\.\s*(?:search|getMediaSource|getTopLists)\b""").containsMatchIn(text)

internal fun standaloneProvider(info: JSONObject, link: String?, previous: MusicSource?): MusicSource {
    val name = info.optString("name").trim().take(48)
    if (name.isBlank() || name == "null") throw ScriptImportError("插件未声明名称或平台。")
    val address = link ?: "file-plugin:$name"
    val id = "mf" + providerKey(address)
    val subscription = previous?.script?.subscription.orEmpty()
    return MusicSource(address, previous?.name ?: name, false,
        ScriptInfo(info.optString("version", "未知").take(32), listOf(id), id, subscription))
}

internal suspend fun providerCall(context: Context, script: String, job: JSONObject): JSONObject =
    JSONObject(runWorker(context, script, job, provider = true))

// MusicFree feeds use both seconds and milliseconds. Explicit units take precedence.
internal fun providerDuration(row: JSONObject): Int {
    fun millis(n: Double) = if (n in 1.0..86400000.0) n.toInt() else 0
    for (key in listOf("durationMs", "duration_ms", "durationMillis", "dt")) {
        millis(row.optDouble(key)).takeIf { it > 0 }?.let { return it }
    }
    field@ for (key in listOf("durationSeconds", "duration", "interval", "timeLength")) {
        val raw = row.optString(key).trim()
        val parts = raw.split(':')
        val seconds = when {
            parts.size in 2..3 -> {
                var total = 0.0
                for ((i, part) in parts.withIndex()) {
                    val n = part.toDoubleOrNull() ?: continue@field
                    if (!n.isFinite() || n < 0 || (i > 0 && n >= 60)) continue@field
                    total = total * 60 + n
                }
                total
            }
            else -> raw.toDoubleOrNull() ?: continue
        }
        val ms = millis(if (key == "duration" && seconds >= 10000) seconds else seconds * 1000)
        if (ms > 0) return ms
    }
    return 0
}

internal fun hasVideo(row: JSONObject): Boolean {
    fun valid(value: Any?) = when (value) {
        is Number -> value.toLong() > 0
        is String -> value.trim().lowercase() !in setOf("", "0", "-1", "false", "null", "undefined")
        else -> false
    }
    val mv = row.optJSONObject("mv")
    return row.optBoolean("hasMV") || row.optBoolean("hasMv") ||
        listOf("mv", "mvId", "mvid", "mv_id", "vid", "videoId", "mvUrl").any { valid(row.opt(it)) } ||
        (mv != null && listOf("id", "vid", "url").any { valid(mv.opt(it)) })
}

internal val Song.hasMv: Boolean
    get() = identifiers["entity"]?.let { runCatching { hasVideo(JSONObject(it)) }.getOrDefault(false) } == true

internal fun actualTier(label: String): String? = when (label) {
    "192 kbps" -> "192k"
    else -> qualityLabels.entries.firstOrNull { it.value == label }?.key
}

// Only a prepared stream can use the resolver's successful tier as an estimate.
internal fun estimatedTier(label: String, ready: Boolean): String? =
    if (ready && label.startsWith("请求 ")) actualTier(label.removePrefix("请求 ")) else null

internal fun tierBadge(key: String) = when (key) {
    "flac" -> "SQ"
    "320k" -> "HQ"
    "128k" -> "LQ"
    else -> qualityLabels[key] ?: ""
}

private val sizePattern = Regex("""([0-9]+(?:[.][0-9]+)?)\s*([KMG]B)""", RegexOption.IGNORE_CASE)

internal fun Song.tierSizes(): Map<String, String> {
    val raw = identifiers["entity"] ?: return emptyMap()
    val tiers = runCatching { JSONObject(raw).optJSONObject("qualities") }.getOrNull() ?: return emptyMap()
    return buildMap {
        for (key in qualityLabels.keys) {
            val entry = tiers.optJSONObject(key) ?: if (key == "flac24bit") tiers.optJSONObject("hires") else null
            val size = entry?.opt("size") ?: continue
            if (size is Number && size.toLong() >= 1024) {
                put(key, java.lang.String.format(java.util.Locale.ROOT, "%.2f MB", size.toDouble() / 1048576))
            } else {
                val match = sizePattern.matchEntire(size.toString().trim()) ?: continue
                if (match.groupValues[1].toDouble() > 0) put(key, match.groupValues[1] + " " + match.groupValues[2].uppercase())
            }
        }
    }
}

internal fun providerTrack(platform: String, item: JSONObject): Song? {
    val title = item.optString("title").ifBlank { item.optString("name") }
    val id = item.optString("id")
    if (title.isBlank() || id.isBlank() || id == "null") return null
    val data = JSONObject(item.toString())
    for (key in listOf("url","headers","cookie","token","authorization","rawLrc","lyric","musicList")) data.remove(key)
    val entity = data.toString()
    if (entity.length > 24576) return null
    val duration = providerDuration(item)
    return Song("lx:$platform:${providerKey(id)}", title.take(256), item.optString("artist").take(256),
        item.optString("album").take(256), artwork(item.optString("artwork")),
        duration, identifiers = mapOf("entity" to entity))
}

internal class MusicCatalog(
    private val platform: String,
    private val window: ResolutionWindow,
    private val source: String,
    private val invoke: (suspend (JSONObject) -> JSONObject)? = null
) {
    private val native = PlatformCatalog(platform)
    private suspend fun <T> load(block: suspend () -> T) =
        window.catalog(source, android.os.SystemClock::elapsedRealtime, block)
    val supported = invoke != null || native.supported

    private suspend fun <T> rows(action: String, query: String = "", list: OnlineList? = null,
                                 parse: (JSONObject) -> T?): List<T> {
        val job = JSONObject().put("action",action).put("query",query)
        if (list != null) {
            require(list.platform == platform)
            job.put("entity", JSONObject(list.entity)).put("chart", list.chart)
        }
        val result = requireNotNull(invoke)(job).getJSONArray("rows")
        return (0 until result.length()).mapNotNull { result.optJSONObject(it)?.let(parse) }
    }

    private suspend fun lists(action: String, query: String = "") = rows(action, query) { row ->
        val name = row.optString("title").ifBlank { row.optString("name") }
        val id = row.optString("id")
        if (name.isBlank() || id.isBlank()) null else OnlineList(
            providerKey(id).take(15).toLong(16), name.take(256), row.optInt("worksNum"),
            artwork(row.optString("artwork").ifBlank { row.optString("coverImg") }),
            platform, action == "charts", row.toString())
    }.distinctBy { it.id }

    private suspend fun tracks(action: String, text: String = "", list: OnlineList? = null) =
        rows(action, text, list) { providerTrack(platform, it) }.distinctBy { it.url }

    suspend fun recommended() = load { if (invoke != null) tracks("recommended") else native.recommended() }
    suspend fun charts() = load { if (invoke != null) lists("charts") else native.charts() }
    suspend fun playlists() = load { if (invoke != null) lists("lists") else native.playlists() }
    suspend fun songs(list: OnlineList) = load { if (invoke != null) tracks("songs", list = list) else native.songs(list) }
    suspend fun search(query: String) = load { if (invoke != null) tracks("search",query) else native.search(query) }
    suspend fun searchLists(query: String) = load { if (invoke != null) lists("searchLists",query) else native.searchLists(query) }
}
