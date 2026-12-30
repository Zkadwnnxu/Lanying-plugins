package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal data class Song(
    val url: String, val title: String, val artist: String, val album: String = "",
    val cover: String = "", val duration: Int = 0, val favorite: Boolean = false, val played: Long = 0,
    val sources: Set<String> = setOf(""), val albumId: String = "",
    val identifiers: Map<String, String> = emptyMap()
) {
    fun json() = JSONObject().put("url", url).put("title", title).put("artist", artist)
        .put("album", album).put("albumId", albumId).put("cover", cover).put("duration", duration)
        .put("identifiers", JSONObject(identifiers)).put("favorite", favorite).put("played", played)
        .put("sources", JSONArray(sources.toList()))
}

internal const val LOCAL = "local"
internal data class MusicSource(val address: String, val name: String, val playlist: Boolean, val script: ScriptInfo? = null) {
    fun json() = JSONObject().put("address", address).put("name", name).put("playlist", playlist)
        .put("script", script?.json())
}

internal fun sourceNameAvailable(sources: List<MusicSource>, address: String, name: String): Boolean =
    name.isNotBlank() && name != "全部音乐" && name != "本地音乐" &&
        sources.none { it.name.equals(name, true) && it.address != address }

internal fun readSources(text: String): List<MusicSource> {
    val rows = JSONArray(text)
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        MusicSource(row.getString("address"), row.getString("name"), row.getBoolean("playlist"),
            row.optJSONObject("script")?.let(::scriptInfo))
    }
}

internal fun List<Song>.fromSource(id: String): List<Song> = when (id) {
    "" -> this
    LOCAL -> filter { it.url.startsWith("content:") }
    else -> filter { id in it.sources }
}

// Resolver scripts provide no playlist. Keep the user's library accessible.
internal fun List<Song>.browsable(id: String, source: MusicSource?): List<Song> =
    if (source?.script != null) this else fromSource(id)

internal fun recommendedTracks(songs: List<Song>) =
    songs.sortedWith(compareByDescending<Song> { it.favorite }.thenBy { it.played })

// An empty membership identifies a pre-upgrade or local import. Keep it on source removal.
internal fun updateTracks(library: List<Song>, address: String, tracks: List<Song>): List<Song> {
    val old = library.associateBy { it.url }
    val added = tracks.distinctBy { it.url }.map { item ->
        val prior = old[item.url]
        item.copy(sources = prior?.sources.orEmpty() + address,
            favorite = prior?.favorite ?: item.favorite, played = prior?.played ?: item.played,
            duration = item.duration.takeIf { it > 0 } ?: prior?.duration ?: 0)
    }
    val urls = added.mapTo(hashSetOf()) { it.url }
    return added + library.mapNotNull { song ->
        when {
            song.url in urls -> null
            address.isEmpty() || address !in song.sources -> song
            song.sources.size == 1 -> null
            else -> song.copy(sources = song.sources - address)
        }
    }
}

internal fun isScriptLink(address: URI?): Boolean =
    address?.path?.endsWith(".js", ignoreCase = true) == true

internal fun scriptDownloadLink(raw: String): String {
    val input = raw.trim()
    val uri = onlineAddress(URI(""), input.replace(" ", "%20"))
    // Change only the route, keeping encoded path segments and the query intact.
    if (!isScriptLink(uri) || !uri.rawPath.matches(Regex("/@s/[^/]+/.+"))) return input
    return uri.toASCIIString().replaceFirst("/@s/", "/sd/")
}

internal fun checkScriptText(text: String): String {
    val start = text.take(512).trimStart()
    if (start.startsWith("<!doctype html", true) || start.startsWith("<html", true)) {
        throw ScriptImportError("链接返回了网页，请检查分享权限或使用 JS 文件直链。")
    }
    return text
}

internal fun onlineAddress(base: URI, raw: String): URI {
    require(raw.isNotBlank()) { "缺少音频地址" }
    return base.resolve(raw.trim()).also {
        require(it.scheme.equals("https", true) && it.host != null && it.userInfo == null) { "仅支持 HTTPS 地址" }
    }
}

internal fun playlist(base: URI, text: String): List<Song> {
    val data = text.removePrefix("\uFEFF").trim()
    val rows = mutableListOf<Song>()
    if (data.startsWith("[") || data.startsWith("{")) {
        val items = if (data.startsWith("[")) JSONArray(data) else JSONObject(data).getJSONArray("tracks")
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val url = onlineAddress(base, item.getString("url"))
            val cover = item.optString("cover").takeIf { it.isNotBlank() }?.let { onlineAddress(base, it).toString() }.orEmpty()
            rows += Song(url.toString(), item.optString("title").ifBlank { url.path.substringAfterLast('/').ifBlank { "在线音频" } },
                item.optString("artist").ifBlank { url.host }, item.optString("album"), cover)
        }
    } else {
        require(!data.startsWith("<")) { "请填写歌单地址，不支持网页" }
        require(!data.contains("#EXT-X-")) { "流媒体清单请用音频直链方式添加" }
        var label = ""
        for (line in data.lineSequence().map { it.trim() }) {
            if (line.startsWith("#EXTINF:")) label = line.substringAfter(',', "")
            if (line.isEmpty() || line.startsWith('#')) continue
            val url = onlineAddress(base, line)
            rows += Song(url.toString(), label.substringAfter(" - ").ifBlank { url.path.substringAfterLast('/') },
                label.substringBefore(" - ", url.host))
            label = ""
        }
    }
    require(rows.size in 1..1000) { "歌单应包含 1 至 1000 首歌曲" }
    return rows.distinctBy { it.url }
}

internal fun importSource(address: String, name: String, list: Boolean): List<Song> {
    val url = onlineAddress(URI(""), address)
    if (!list) return listOf(Song(url.toString(), name.trim().ifEmpty {
        url.path.substringAfterLast('/').ifBlank { "在线音频" }
    }, url.host))
    return playlist(url, downloadSource(address))
}

internal class SourceHttpError(val status: Int) : java.io.IOException()

internal fun downloadSource(address: String): String {
    val connection = onlineAddress(URI(""), address).toURL().openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.instanceFollowRedirects = false
        val status = connection.responseCode
        if (status !in 200..299) throw SourceHttpError(status)
        return readSourceText(connection.inputStream)
    } finally {
        connection.disconnect()
    }
}

internal fun localSong(context: Context, uri: Uri): Song {
    val resolver = context.contentResolver
    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "本地音频"
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(context, uri)
        fun tag(key: Int) = reader.extractMetadata(key).orEmpty()
        val cover = reader.embeddedPicture?.takeIf { it.size <= 5000000 }?.let {
            File(context.filesDir, "cover-${UUID.nameUUIDFromBytes(uri.toString().toByteArray())}.jpg").apply { writeBytes(it) }.absolutePath
        }.orEmpty()
        return Song(uri.toString(), tag(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank { name.substringBeforeLast('.') },
            tag(MediaMetadataRetriever.METADATA_KEY_ARTIST).ifBlank { "本地音乐" },
            tag(MediaMetadataRetriever.METADATA_KEY_ALBUM), cover,
            tag(MediaMetadataRetriever.METADATA_KEY_DURATION).toIntOrNull() ?: 0)
    } finally {
        reader.release()
    }
}

internal fun readSongs(text: String): List<Song> {
    val rows = JSONArray(text)
    return List(rows.length()) { index ->
        val s = rows.getJSONObject(index)
        val stored = s.optInt("duration")
        val legacySeconds = stored in 1..999 && s.optJSONObject("identifiers")?.has("entity") == true
        Song(s.getString("url"), s.getString("title"), s.getString("artist"), s.optString("album"),
            s.optString("cover"), if (legacySeconds) stored * 1000 else stored, s.optBoolean("favorite"), s.optLong("played"),
            s.optJSONArray("sources")?.let { ids -> List(ids.length()) { ids.getString(it) }.toSet() } ?: setOf(""),
            albumId = s.optString("albumId"),
            identifiers = s.optJSONObject("identifiers")?.let { ids ->
                ids.keys().asSequence().associateWith { ids.getString(it) }
            }.orEmpty())
    }
}
