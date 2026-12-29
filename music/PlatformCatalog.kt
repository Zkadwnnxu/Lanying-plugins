package com.github.tvbox.osc.mobile.ext.music

import okhttp3.MediaType
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

private val trackKey = Regex("lx:(wy|kg|kw|tx|mg|mf[0-9a-f]{16}):[a-zA-Z0-9_-]{1,128}")
internal val Song.platform get() = trackKey.matchEntire(url)?.groupValues?.get(1)

private fun JSONObject.text(vararg keys: String) = keys.asSequence()
    .mapNotNull { opt(it) as? String ?: (opt(it) as? Number)?.toString() }
    .map { it.replace(Regex("<[^>]+>"), "").trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

private fun JSONArray.rows(): List<JSONObject> = buildList {
    for (i in 0 until length()) {
        optJSONObject(i)?.let { add(it) }
        optJSONArray(i)?.let { nested ->
            for (j in 0 until nested.length()) nested.optJSONObject(j)?.let { add(it) }
        }
    }
}

internal fun platformTrack(platform: String, row: JSONObject): Song? = with(row) {
    val id = when (platform) {
        "kw" -> text("MUSICRID","id","musicrid").removePrefix("MUSIC_")
        "kg" -> text("audio_id","Audioid","audioid","album_audio_id","FileHash","hash")
        "tx" -> text("mid")
        "mg" -> text("songId","id")
        else -> return null
    }
    val title = text("SongName","songName","songname","NAME","title","name")
        .ifEmpty { text("filename").substringAfter(" - ") }
    if (title.isEmpty() || id == "0" || !id.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) return null
    val singers = optJSONArray("singer") ?: optJSONArray("singers")
    val artist = singers?.rows()?.joinToString(" / ") { it.text("name") }
        ?: text("ARTIST","artist","SingerName","singer","h5_author_name").ifEmpty { text("filename").substringBefore(" - ", "") }
    val album = optJSONObject("album") ?: optJSONArray("albums")?.optJSONObject(0)
    val mid = album?.text("mid").orEmpty()
    val cover = if (platform == "tx" && mid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$mid.jpg"
        else text("album_sizable_cover","imgurl","pic").ifEmpty {
            (optJSONArray("imgItems") ?: optJSONArray("albumImgs"))?.optJSONObject(0)?.text("img","imgUrl").orEmpty()
        }
    val ids = when (platform) {
        "tx" -> mapOf("songId" to text("id"), "albumMid" to mid, "strMediaMid" to optJSONObject("file")?.text("media_mid").orEmpty())
        "kg" -> mapOf("hash" to text("FileHash","hash"))
        "mg" -> mapOf("copyrightId" to text("copyrightId"))
        else -> emptyMap()
    }
    val seconds = text("interval","duration","Duration","DURATION").toIntOrNull() ?: 0
    Song("lx:$platform:$id", title, artist, album?.text("name") ?: text("album","AlbumName","ALBUM"),
        artwork(cover.replace("{size}", "240")), seconds.coerceIn(0, 86400) * 1000,
        albumId = album?.text("id") ?: text("album_id","albumid","ALBUMID","AlbumID"),
        identifiers = ids.filterValues { it.isNotEmpty() })
}

internal class PlatformCatalog(private val platform: String) {
    val supported = platform in setOf("wy","tx","kw","kg","mg")
    private fun get(url: String) = metadata(Request.Builder().url(url).build())

    private fun qq(module: String, method: String, vararg params: Pair<String, Any>): JSONObject {
        val payload = JSONObject().put("comm", JSONObject(mapOf("ct" to 20, "cv" to 1859, "format" to "json")))
            .put("req", JSONObject().put("module", module).put("method", method).put("param", JSONObject().apply { for ((key, value) in params) put(key, value) }))
        val body = RequestBody.create(MediaType.parse("application/json"), payload.toString())
        return metadata(Request.Builder().url("https://u.y.qq.com/cgi-bin/musicu.fcg").post(body).build())
            .getJSONObject("req").also { if (it.optInt("code") != 0) throw java.io.IOException("QQ 目录请求失败") }
            .getJSONObject("data")
    }

    private fun tracks(rows: JSONArray) = rows.rows().mapNotNull { platformTrack(platform, it) }.distinctBy { it.url }

    private fun lists(rows: JSONArray, chart: Boolean = false) = rows.rows().mapNotNull {
        val id = it.text("sourceid","rankid","specialid","playlistid","dissid","tid","id").toLongOrNull()
        val name = it.text("disname","rankname","specialname","topTitle","dissname","title","name")
        val cover = it.text("pic","img","imgurl","banner_9","picUrl","cover_url_medium","logo","musicListPicUrl")
        if (id == null || id <= 0 || name.isEmpty()) null else OnlineList(id, name,
            it.text("total","songcount","musicNum","song_cnt","song_count").toIntOrNull() ?: 0,
            artwork(cover.replace("{size}", "240")), platform, chart)
    }.distinctBy { it.id }

    fun charts(): List<OnlineList> = when (platform) {
        "wy" -> OnlineCatalog.charts()
        "kw" -> lists(get("https://qukudata.kuwo.cn/q.k?op=query&cont=tree&node=2&pn=0&rn=200&fmt=json&level=2").getJSONArray("child"), true)
        "kg" -> lists(get("https://m.kugou.com/rank/list&json=true").getJSONObject("rank").getJSONArray("list"), true)
        "tx" -> lists(get("https://c.y.qq.com/v8/fcg-bin/fcg_myqq_toplist.fcg?format=json").getJSONObject("data").getJSONArray("topList"), true)
        "mg" -> searchLists("热歌榜")
        else -> emptyList()
    }

    fun playlists(): List<OnlineList> = when (platform) {
        "wy" -> OnlineCatalog.playlists()
        "kw" -> lists(get("https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?pn=1&rn=36&order=hot").getJSONObject("data").getJSONArray("data"))
        "kg" -> lists(get("https://m.kugou.com/plist/index&json=true").getJSONObject("plist").getJSONObject("list").getJSONArray("info"))
        "tx" -> lists(qq("playlist.PlayListPlazaServer","get_playlist_by_tag","id" to 10000000,"sin" to 0,
            "size" to 30,"order" to 5,"cur_page" to 1).getJSONArray("v_playlist"))
        "mg" -> searchLists("精选")
        else -> emptyList()
    }

    fun recommended(): List<Song> {
        val id = when (platform) {
            "wy" -> 3778678L
            "kw" -> 16L
            "kg" -> 8888L
            "tx" -> 26L
            else -> return playlists().firstOrNull()?.let(::songs).orEmpty()
        }
        return songs(OnlineList(id, "", 0, "", platform, true))
    }

    fun songs(list: OnlineList): List<Song> {
        require(list.platform == platform && list.id > 0)
        val id = list.id
        return when (platform) {
            "wy" -> OnlineCatalog.songs(id)
            "kw" -> tracks(get(if (list.chart)
                "https://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=100&type=bang&data=content&id=$id&show_copyright_off=0&pcmp4=1&isbang=1"
                else "https://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=$id&pn=0&rn=100&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1").getJSONArray("musiclist"))
            "kg" -> if (list.chart) tracks(get("https://m.kugou.com/rank/info/?rankid=$id&page=1&json=true").getJSONObject("songs").getJSONArray("list"))
                else tracks(get("https://mobileservice.kugou.com/api/v3/special/song?specialid=$id&page=1&pagesize=100&version=9108&plat=0").getJSONObject("data").getJSONArray("info"))
            "tx" -> if (list.chart) tracks(qq("musicToplist.ToplistInfoServer","GetDetail","topid" to id,"num" to 100).getJSONArray("songInfoList"))
                else tracks(qq("music.srfDissInfo.aiDissInfo","uniform_get_Dissinfo","disstid" to id,"song_begin" to 0,
                    "song_num" to 100,"onlysong" to 1,"orderlist" to 1).getJSONArray("songlist"))
            "mg" -> tracks(get("https://app.c.nf.migu.cn/MIGUM2.0/v1.0/user/queryMusicListSongs.do?musicListId=$id&pageNo=1&pageSize=30").getJSONArray("list"))
            else -> emptyList()
        }
    }

    private fun find(text: String, playlist: Boolean): JSONArray {
        val q = URLEncoder.encode(text, "UTF-8")
        return when (platform) {
            "kw" -> get("https://search.kuwo.cn/r.s?client=kt&all=$q&pn=0&rn=30&ft=${if (playlist) "playlist" else "music"}&encoding=utf8&rformat=json&vermerge=1&mobi=1").getJSONArray("abslist")
            "kg" -> if (playlist) get("https://msearchretry.kugou.com/api/v3/search/special?keyword=$q&page=1&pagesize=30&showtype=10&filter=0&version=7910&sver=2").getJSONObject("data").getJSONArray("info")
                else get("https://songsearch.kugou.com/song_search_v2?keyword=$q&page=1&pagesize=30&userid=0&platform=WebFilter&filter=2").getJSONObject("data").getJSONArray("lists")
            "tx" -> qq("music.search.SearchCgiService","DoSearchForQQMusicDesktop","query" to text,"num_per_page" to 30,
                "page_num" to 1,"search_type" to (if (playlist) 3 else 0)).getJSONObject("body").getJSONObject(if (playlist) "songlist" else "song").getJSONArray("list")
            "mg" -> {
                val key = if (playlist) "songList" else "song"
                get("https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/search_all.do?isCopyright=1&isCorrect=1&pageNo=1&pageSize=30&searchSwitch=%7B%22$key%22%3A1%7D&sort=0&text=$q")
                    .getJSONObject("${key}ResultData").getJSONArray(if (playlist) "result" else "resultList")
            }
            else -> JSONArray()
        }
    }

    fun search(text: String) = if (platform == "wy") OnlineCatalog.search(text) else tracks(find(text, false))
    fun searchLists(text: String) = if (platform == "wy") OnlineCatalog.searchLists(text) else lists(find(text, true))
}
