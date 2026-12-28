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
    val cover: String = "", val duration: Int = 0, val favorite: Boolean = false, val played: Long = 0
) {
    fun json() = JSONObject().put("url", url).put("title", title).put("artist", artist)
        .put("album", album).put("cover", cover).put("duration", duration)
        .put("favorite", favorite).put("played", played)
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
    val connection = url.toURL().openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.instanceFollowRedirects = false
        require(connection.responseCode in 200..299) { "歌单请求失败 HTTP ${connection.responseCode}" }
        val text = connection.inputStream.bufferedReader().use { reader ->
            buildString {
                val buffer = CharArray(8192)
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    require(length + n <= 1024 * 1024) { "歌单超过大小限制" }
                    append(buffer, 0, n)
                }
            }
        }
        return playlist(url, text)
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
        Song(s.getString("url"), s.getString("title"), s.getString("artist"), s.optString("album"),
            s.optString("cover"), s.optInt("duration"), s.optBoolean("favorite"), s.optLong("played"))
    }
}
