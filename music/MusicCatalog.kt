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

internal fun providerTrack(platform: String, item: JSONObject): Song? {
    val title = item.optString("title").ifBlank { item.optString("name") }
    val id = item.optString("id")
    if (title.isBlank() || id.isBlank() || id == "null") return null
    val data = JSONObject(item.toString())
    for (key in listOf("url","headers","cookie","token","authorization","rawLrc","lyric","musicList")) data.remove(key)
    val entity = data.toString()
    if (entity.length > 24576) return null
    val duration = item.optLong("duration").coerceIn(0,86400000).toInt()
    return Song("lx:$platform:${providerKey(id)}", title.take(256), item.optString("artist").take(256),
        item.optString("album").take(256), artwork(item.optString("artwork")),
        duration, identifiers = mapOf("entity" to entity))
}

internal class MusicCatalog(
    private val platform: String,
    private val invoke: (suspend (JSONObject) -> JSONObject)? = null
) {
    private val native = PlatformCatalog(platform)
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

    suspend fun recommended() = if (invoke != null) tracks("recommended") else native.recommended()
    suspend fun charts() = if (invoke != null) lists("charts") else native.charts()
    suspend fun playlists() = if (invoke != null) lists("lists") else native.playlists()
    suspend fun songs(list: OnlineList) = if (invoke != null) tracks("songs", list = list) else native.songs(list)
    suspend fun search(query: String) = if (invoke != null) tracks("search",query) else native.search(query)
    suspend fun searchLists(query: String) = if (invoke != null) lists("searchLists",query) else native.searchLists(query)
}
