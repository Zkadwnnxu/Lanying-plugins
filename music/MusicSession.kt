package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.*
import org.json.JSONArray

internal class MusicSession(private val context: Context) {
    private val prefs = context.getSharedPreferences("lanying.music", Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
    var error by mutableStateOf<String?>(null)
    var library by mutableStateOf(runCatching { readSongs(prefs.getString("songs", "[]")!!) }
        .getOrElse { error = "曲库读取失败"; emptyList() })
        private set
    var queue by mutableStateOf(emptyList<String>())
        private set
    var current by mutableStateOf<String?>(null)
        private set
    val song get() = library.firstOrNull { it.url == current }
    var mode by mutableIntStateOf(prefs.getInt("mode", 0))
        private set
    var playing by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var duration by mutableIntStateOf(0)
        private set
    var position by mutableIntStateOf(0)
        private set
    var onPage by mutableStateOf(false)
    private var player: MediaPlayer? = null

    private fun save(items: List<Song>) {
        library = items
        prefs.edit().putString("songs", JSONArray(items.map { it.json() }).toString()).apply()
    }

    fun add(items: List<Song>) {
        val old = library.associateBy { it.url }
        save((items.map { s -> old[s.url]?.let { s.copy(favorite = it.favorite, played = it.played) } ?: s } +
            library).distinctBy { it.url })
    }

    fun favorite(item: Song) = save(library.map { if (it.url == item.url) it.copy(favorite = !it.favorite) else it })

    fun remove(item: Song) {
        if (item.url == current) stop()
        queue = queue - item.url
        save(library.filterNot { it.url == item.url })
        if (item.url.startsWith("content:")) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(Uri.parse(item.url), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.onFailure { error = "歌曲已移出，文件访问权限未释放" }
            if (item.cover.startsWith(context.filesDir.absolutePath + "/cover-")) java.io.File(item.cover).delete()
        }
    }

    fun cycle() {
        mode = (mode + 1) % 3
        prefs.edit().putInt("mode", mode).apply()
    }

    fun start(item: Song, items: List<Song>) {
        queue = items.map { it.url }
        play(item.url)
    }

    fun skip(step: Int, automatic: Boolean = false) {
        if (queue.isEmpty()) return
        val target = when {
            automatic && mode == 1 -> current ?: return
            mode == 2 && queue.size > 1 -> queue.filterNot { it == current }.random()
            else -> queue[Math.floorMod(queue.indexOf(current) + step, queue.size)]
        }
        play(target)
    }

    private fun play(url: String) {
        stop()
        error = null
        current = url
        val mp = MediaPlayer()
        player = mp
        mp.setAudioAttributes(attrs)
        mp.setOnPreparedListener {
            if (it !== player) return@setOnPreparedListener
            duration = it.duration.coerceAtLeast(0)
            ready = true
            toggle()
            if (playing) save(library.map { s -> if (s.url == url) s.copy(played = System.currentTimeMillis(), duration = duration) else s })
        }
        mp.setOnCompletionListener { if (it === player) skip(1, true) }
        mp.setOnErrorListener { failed, what, extra ->
            if (failed === player) {
                stop()
                error = "无法播放该音频 ($what / $extra)"
            }
            true
        }
        try {
            mp.setDataSource(context, Uri.parse(url))
            mp.prepareAsync()
        } catch (e: Exception) {
            stop()
            error = "无法打开音频，请检查文件权限或在线地址"
        }
    }

    fun toggle() {
        val mp = player ?: return
        if (!ready) return
        if (playing) pause()
        else if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            mp.start()
            playing = true
        } else error = "暂时无法获取音频焦点"
    }

    private fun pause() {
        if (playing) player?.pause()
        playing = false
        audio.abandonAudioFocusRequest(focus)
    }

    fun tick() { if (playing) position = player?.currentPosition ?: 0 }
    fun seek(ms: Int) {
        if (!ready || duration == 0) return
        position = ms.coerceIn(0, duration)
        player?.seekTo(position)
    }

    fun stop() {
        val old = player
        player = null
        old?.release()
        audio.abandonAudioFocusRequest(focus)
        current = null
        ready = false
        playing = false
        duration = 0
        position = 0
    }
}
