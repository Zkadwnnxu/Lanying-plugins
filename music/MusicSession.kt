package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.*
import org.json.JSONArray
import kotlinx.coroutines.*
import java.io.File
import android.util.AtomicFile
import java.security.MessageDigest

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
    var sources by mutableStateOf(runCatching { readSources(prefs.getString("sources", "[]")!!) }
        .getOrElse { error = "音乐源读取失败"; emptyList() })
        private set
    var selected by mutableStateOf(prefs.getString("selected", "").orEmpty()
        .takeIf { id -> id == LOCAL || sources.any { it.address == id } }.orEmpty())
        private set
    val source get() = sources.find { it.address == selected }
    val catalogPlatform get() = source?.script?.active ?: if (selected.isEmpty()) "wy" else ""
    val sourceName get() = when (selected) {
        LOCAL -> "本地音乐"
        else -> source?.script?.platformName ?: source?.name ?: "全部音乐"
    }
    val visible by derivedStateOf { library.browsable(selected, source) }
    var queue by mutableStateOf(emptyList<String>())
        private set
    var current by mutableStateOf<String?>(null)
        private set
    private var streamed by mutableStateOf(emptyList<Song>())
    val queueSongs get() = (streamed + library).associateBy { it.url }.let { rows -> queue.mapNotNull(rows::get) }
    val song get() = library.firstOrNull { it.url == current } ?: streamed.find { it.url == current }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var resolving: Job? = null
    private var queueResolver: MusicSource? = null
    var options by mutableStateOf(emptyList<String>())
        private set
    var preferred by mutableStateOf("")
        private set
    private fun qualityKey(resolver: MusicSource, item: Song) = "quality:${resolver.address}:${item.platform}"

    fun selectQuality(value: String) {
        val resolver = queueResolver ?: return
        val item = song ?: return
        require(value.isEmpty() || value in options)
        preferred = value
        prefs.edit().putString(qualityKey(resolver, item), value).apply()
    }

    private val window = ResolutionWindow()

    private fun limited(source: String): Boolean {
        val wait = window.remaining(source, android.os.SystemClock.elapsedRealtime())
        if (wait == 0L) return false
        error = "音源请求过于频繁，请在 $wait 秒后重试或切换音源。"
        return true
    }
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

    fun select(id: String) {
        if (id == selected) return
        selected = id
        prefs.edit().putString("selected", id).apply()
    }

    fun selectPlatform(item: MusicSource, platform: String) {
        val profile = requireNotNull(item.script)
        require(platform in profile.platforms)
        sources = sources.map { if (it.address == item.address) it.copy(script = profile.copy(active = platform)) else it }
        selected = item.address
        prefs.edit().putString("sources", JSONArray(sources.map { it.json() }).toString())
            .putString("selected", selected).apply()
    }

    private fun scriptFile(id: String): AtomicFile {
        val key = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return AtomicFile(File(context.noBackupFilesDir, "music-$key.js"))
    }

    private var presetAttempted = false
    fun importPreset() {
        if (presetAttempted) return
        presetAttempted = true
        val link = prefs.getString("pendingScript", null) ?: return
        scope.launch {
            try {
                if (sources.none { it.address == link }) {
                    val text = withContext(Dispatchers.IO) { downloadSource(link) }
                    val item = inspectScript(context, text, link)
                    if (sources.none { it.address == link }) {
                        registerScript(item, text, activate = selected.isEmpty() && sources.isEmpty() && library.isEmpty())
                    }
                }
                prefs.edit().remove("pendingScript").apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "内置音乐源导入失败（${e.javaClass.simpleName}），下次启动重试。"
            }
        }
    }

    suspend fun registerScript(item: MusicSource, text: String, activate: Boolean = true) {
        val profile = requireNotNull(item.script)
        require(sourceNameAvailable(sources, item.address, item.name))
        val old = sources.find { it.address == item.address }
        require(old == null || old.script != null)
        withContext(Dispatchers.IO) {
            val file = scriptFile(item.address)
            val stream = file.startWrite()
            try {
                stream.write(text.toByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
        sources = sources.filterNot { it.address == item.address } + item
        if (activate) selectPlatform(item, old?.script?.active?.takeIf { it in profile.platforms } ?: profile.active)
        else prefs.edit().putString("sources", JSONArray(sources.map { it.json() }).toString()).apply()
    }

    fun update(source: MusicSource?, items: List<Song>) {
        val id = source?.address.orEmpty()
        require(items.isEmpty() || sources.none { it.address == id && it.script != null })
        val next = updateTracks(library, id, items)
        if (source != null) sources = sources.filterNot { it.address == id } +
            (if (items.isEmpty()) emptyList() else listOf(source))
        if (items.isEmpty() && source?.script != null) {
            if (queueResolver?.address == id) { stop(); queueResolver = null }
            scriptFile(id).delete()
        }
        val urls = (next + streamed).mapTo(hashSetOf()) { it.url }
        if (current != null && current !in urls) stop()
        queue = queue.filter { it in urls }
        library = next
        selected = when {
            source == null -> LOCAL
            items.isNotEmpty() -> id
            selected == id -> ""
            else -> selected
        }
        prefs.edit().putString("selected", selected)
            .putString("sources", JSONArray(sources.map { it.json() }).toString())
            .putString("songs", JSONArray(next.map { it.json() }).toString()).apply()
    }

    private fun rememberTrack(item: Song, change: (Song) -> Song) {
        val old = library.find { it.url == item.url }
        if (old == null) save(listOf(change(item)) + library)
        else save(library.map { if (it.url == item.url) change(it) else it })
    }

    fun favorite(item: Song) = rememberTrack(item) { it.copy(favorite = !it.favorite) }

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
        val resolver = source?.takeIf { it.script != null }
        if (item.url.startsWith("lx:") && item.platform !in resolver?.script?.platforms.orEmpty()) {
            error = "当前音源不支持这首歌所属的平台。"
            return
        }
        if (item.url.startsWith("lx:") && resolver != null) {
            if (window.duplicate(queueResolver?.address, current, resolver.address, item.url, resolving?.isActive == true)) return
            if (limited(resolver.address)) return
        }
        queueResolver = resolver
        streamed = items.filter { it.url.startsWith("lx:") }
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
        options = emptyList()
        if (!url.startsWith("lx:")) {
            prepare(url, url)
            return
        }
        val item = song
        val resolver = queueResolver
        if (item == null || resolver == null || item.platform !in resolver.script?.platforms.orEmpty()) {
            stop()
            error = "队列音源不支持这首歌所属的平台。"
            return
        }
        if (limited(resolver.address)) { stop(); return }
        resolving = scope.launch {
            try {
                val script = withContext(Dispatchers.IO) {
                    try { readSourceText(scriptFile(resolver.address).openRead()) }
                    catch (e: java.io.FileNotFoundException) { throw ScriptImportError("旧版只保存了平台信息，请重新导入一次 JS 脚本。") }
                }
                val key = qualityKey(resolver, item)
                preferred = prefs.getString(key, "").orEmpty()
                val address = resolveTrack(context, script, item, preferred) {
                    options = it
                    if (preferred !in it) preferred = ""
                }
                ensureActive()
                if (current == url) prepare(url, address)
            } catch (e: CancellationException) { throw e }
            catch (e: SourceLimited) {
                stop()
                window.limit(resolver.address, e.seconds, android.os.SystemClock.elapsedRealtime())
                limited(resolver.address)
            }
            catch (e: Exception) {
                stop()
                error = (e as? ScriptImportError)?.message ?: "解析失败，请检查音源或网络。"
            }
        }
    }

    private fun prepare(url: String, address: String) {
        val mp = MediaPlayer()
        player = mp
        mp.setAudioAttributes(attrs)
        mp.setOnPreparedListener {
            if (it !== player) return@setOnPreparedListener
            duration = it.duration.coerceAtLeast(0)
            ready = true
            toggle()
            if (playing) song?.let { item ->
                rememberTrack(item) { it.copy(played = System.currentTimeMillis(), duration = duration) }
            }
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
            if (url.startsWith("lx:")) mp.setDataSource(context, Uri.parse(address), mapOf("android-allow-cross-domain-redirect" to "0"))
            else mp.setDataSource(context, Uri.parse(address))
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
        resolving?.cancel()
        resolving = null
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
