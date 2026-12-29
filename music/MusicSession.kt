package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.*
import java.io.File
import android.util.AtomicFile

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
        else -> source?.takeIf { it.provider }?.name ?: source?.script?.platformName ?: source?.name ?: "全部音乐"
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
    var currentQuality by mutableStateOf("未知")
        private set
    private var requestedQuality = ""
    var options by mutableStateOf(emptyList<String>())
        private set
    var preferred by mutableStateOf("")
        private set
    private fun qualityKey(resolver: MusicSource, item: Song) = "quality:${resolver.address}:${item.platform}"

    var switchingQuality by mutableStateOf(false)
        private set

    fun selectQuality(value: String) {
        val item = song ?: return
        val resolver = resolverFor(item) ?: return
        val old = player ?: return
        if (!ready || switchingQuality || limited(resolver.address)) return
        require(value.isEmpty() || value in options)
        switchingQuality = true
        error = null
        resolving = scope.launch(start = CoroutineStart.LAZY) {
            var candidate: MediaPlayer? = null
            try {
                var choices = options
                var requested = value
                val update: (List<String>, String) -> Unit = { list, quality ->
                    choices = list
                    requested = quality
                }
                val script = scriptText(resolver)
                var detected: String? = null
                val address = if (resolver.provider) providerPlayback(script, item, value, update) { detected = it }
                    else resolveTrack(context, script, item, value, update)
                ensureActive()
                if (value.isNotEmpty() && requested != value) throw ScriptImportError("音源不支持所选音质。")
                val next = MediaPlayer()
                candidate = next
                next.setAudioAttributes(attrs)
                val prepared = CompletableDeferred<Unit>()
                val positioned = CompletableDeferred<Unit>()
                next.setOnErrorListener { _, _, _ ->
                    val failure = ScriptImportError("新音质加载失败，保留原音质。")
                    prepared.completeExceptionally(failure)
                    positioned.completeExceptionally(failure)
                    true
                }
                next.setOnPreparedListener { prepared.complete(Unit) }
                next.setOnSeekCompleteListener { positioned.complete(Unit) }
                next.setDataSource(context, Uri.parse(address), mapOf("android-allow-cross-domain-redirect" to "0"))
                next.prepareAsync()
                withTimeout(20000) { prepared.await() }
                val target = resumePosition(old.currentPosition, next.duration)
                if (target > 0) {
                    next.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST)
                    withTimeout(8000) { positioned.await() }
                }
                ensureActive()
                if (player !== old) return@launch
                next.setOnSeekCompleteListener(null)
                next.setOnPreparedListener(null)
                attachPlaybackListeners(next)
                if (playing) next.start()
                player = next
                candidate = null
                old.release()
                position = target
                duration = next.duration.coerceAtLeast(0)
                options = choices
                preferred = value
                requestedQuality = requested
                refreshQuality(next, address, detected)
                prefs.edit().putString(qualityKey(resolver, item), value).apply()
            } catch (_: TimeoutCancellationException) {
                error = "切换音质超时，保留原音质。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceLimited) {
                window.limit(resolver.address, e.seconds, android.os.SystemClock.elapsedRealtime())
                limited(resolver.address)
            } catch (e: Exception) {
                error = (e as? ScriptImportError)?.message ?: "切换音质失败，保留原音质。"
            } finally {
                candidate?.release()
                if (current == item.url && resolving === coroutineContext[Job]) switchingQuality = false
            }
        }
        resolving?.start()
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
        cancelPendingResolution()
        selected = id
        prefs.edit().putString("selected", id).apply()
    }

    private fun cancelPendingResolution() {
        if (player == null && resolving?.isActive == true) stop()
    }

    fun selectPlatform(item: MusicSource, platform: String) {
        val profile = requireNotNull(item.script)
        require(platform in profile.platforms)
        if (selected != item.address || profile.active != platform) cancelPendingResolution()
        sources = sources.map { if (it.address == item.address) it.copy(script = profile.copy(active = platform)) else it }
        selected = item.address
        prefs.edit().putString("sources", JSONArray(sources.map { it.json() }).toString())
            .putString("selected", selected).apply()
    }

    private fun scriptFile(id: String) = AtomicFile(File(context.noBackupFilesDir, "music-${scriptKey(id)}.js"))

    private var presetAttempted = false
    fun importPreset() {
        if (presetAttempted) return
        presetAttempted = true
        val link = prefs.getString("pendingSubscription", null)?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            try {
                val retired = prefs.getString("retiredPreset", null)
                val previous = sources.firstOrNull { it.script != null && scriptKey(it.address) == retired }
                if (previous != null) {
                    sources = sources - previous
                    if (selected == previous.address) select("")
                    prefs.edit().putString("sources", JSONArray(sources.map { it.json() }).toString()).apply()
                    withContext(Dispatchers.IO) { scriptFile(previous.address).delete() }
                }
                val report = subscribe(link, selectFirst = selected.isEmpty(), preset = true)
                if (prefs.contains("pendingSubscription")) error = "$report，未完成的插件下次启动重试。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "内置音乐订阅导入失败（${e.javaClass.simpleName}），下次启动重试。"
            }
        }
    }

    suspend fun inspectMusicScript(text: String, link: String?): MusicSource {
        if (!providerModule(text)) return inspectScript(context, text, link)
        val info = try {
            providerCall(context, text, JSONObject().put("action", "inspect"))
        } catch (e: ScriptImportError) {
            if ("@name" in text.take(4096) && "lx" in text) return inspectScript(context, text, link)
            throw e
        }
        return standaloneProvider(info, link, sources.find { it.address == link && it.provider })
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
        if (activate) {
            selectPlatform(item, old?.script?.active?.takeIf { it in profile.platforms } ?: profile.active)
            if (item.provider) catalogRevision++
        }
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

    var catalogRevision by mutableIntStateOf(0)
        private set

    fun catalog(): MusicCatalog {
        val currentSource = source?.takeIf { it.provider } ?: return MusicCatalog(catalogPlatform)
        return MusicCatalog(catalogPlatform) { job -> providerCall(context, scriptText(currentSource), job) }
    }

    private suspend fun scriptText(source: MusicSource): String = withContext(Dispatchers.IO) {
        readSourceText(scriptFile(source.address).openRead())
    }

    suspend fun subscribe(link: String, selectFirst: Boolean, preset: Boolean = false): String {
        val entries = withContext(Dispatchers.IO) {
            subscriptionEntries(providerDownload(link))
        }
        val failed = mutableListOf<String>()
        var first: String? = null
        for (entry in entries) {
            try {
                val existing = sources.find { it.address == entry.url }
                require(existing == null || (existing.provider && existing.script?.subscription.orEmpty() in setOf("", link)))
                if (preset && existing?.script?.subscription == link && scriptFile(entry.url).baseFile.isFile) {
                    if (first == null) first = entry.url
                    continue
                }
                val text = withContext(Dispatchers.IO) { providerDownload(entry.url) }
                val info = providerCall(context, text, JSONObject().put("action","inspect"))
                val id = "mf" + providerKey(entry.url)
                val profile = ScriptInfo(info.optString("version").ifBlank { entry.version }.take(32), listOf(id), id, link)
                val name = existing?.name ?: if (sourceNameAvailable(sources, entry.url, entry.name)) entry.name
                    else "${entry.name} · ${id.takeLast(4)}"
                registerScript(MusicSource(entry.url, name, false, profile), text, activate = false)
                if (first == null) first = entry.url
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                failed.add("${entry.name}（${(e as? ScriptImportError)?.message ?: e.javaClass.simpleName}）")
            }
        }
        if (selectFirst && (!preset || selected.isEmpty())) first?.let(::select)
        if (failed.isEmpty() && prefs.getString("pendingSubscription", null) == link) {
            prefs.edit().remove("pendingSubscription").remove("retiredPreset").apply()
        }
        catalogRevision++
        return "已导入 ${entries.size - failed.size}/${entries.size} 个音乐插件" +
            if (failed.isEmpty()) "" else "\n未导入：" + failed.joinToString("、")
    }

    private fun resolverFor(item: Song): MusicSource? {
        val platform = item.platform ?: return null
        return if (platform.startsWith("mf")) sources.find { it.provider && it.script?.active == platform }
            else queueResolver?.takeIf { !it.provider && platform in it.script?.platforms.orEmpty() }
                ?: sources.firstOrNull { !it.provider && platform in it.script?.platforms.orEmpty() }
    }

    suspend fun lyrics(item: Song): String {
        val source = resolverFor(item) ?: return ""
        if (source.provider) {
            val job = JSONObject().put("action","lyrics").put("entity", JSONObject(item.identifiers.getValue("entity")))
            return providerCall(context, scriptText(source), job).optString("lyric").take(120000)
        }
        val track = lxInput(item).put("action", "lyric")
        return JSONObject(runWorker(context, scriptText(source), track)).optString("lyric")
    }

    private suspend fun providerPlayback(script: String, item: Song, preferred: String, onOptions: (List<String>, String) -> Unit, onDetected: (String) -> Unit): String {
        val job = JSONObject().put("action","play").put("entity",JSONObject(item.identifiers.getValue("entity")))
            .put("quality", preferred).put("direct", true)
        val result = providerCall(context, script, job)
        val prepared = result.optJSONObject("prepared")
        if (prepared != null) {
            val platform = prepared.getString("source")
            val lx = sources.firstOrNull { !it.provider && it.script?.active == platform }
                ?: sources.firstOrNull { !it.provider && platform in it.script?.platforms.orEmpty() }
            if (lx != null) {
                if (limited(lx.address)) throw ScriptImportError(error ?: "音源请求过于频繁")
                val allowed = providerOptions(result.optJSONArray("options"))
                val direct = result.optBoolean("direct")
                val track = JSONObject().put("source", platform).put("allowed", JSONArray(allowed))
                    .put("musicInfo", prepared.getJSONObject("musicInfo")).put("preferred", preferred)
                return runWorker(context, scriptText(lx), track, { choices, requested ->
                    onOptions(if (direct && allowed.isNotEmpty()) allowed else choices, requested)
                })
            }
            throw ScriptImportError("插件只提供解析参数，缺少支持${platformLabel(platform)}的 LX 音源。")
        }
        val reported = reportedQuality(preferred, result.optString("reported"))
        ((result.opt("probeQuality") as? String) ?: qualityLabels[reported])?.let(onDetected)
        onOptions(providerOptions(result.optJSONArray("options")), reported ?: result.optString("requested"))
        val url = result.optString("url")
        return withContext(Dispatchers.IO) { checkedPlaybackUrl(url) }
    }

    fun start(item: Song, items: List<Song>) {
        val resolver = source?.takeIf { item.platform in it.script?.platforms.orEmpty() } ?: resolverFor(item)
        if (item.url.startsWith("lx:") && resolver == null) {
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
        val resolver = item?.let(::resolverFor)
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
                val updateOptions: (List<String>, String) -> Unit = { choices, requested ->
                    options = choices
                    requestedQuality = requested
                    if (preferred !in choices) preferred = ""
                }
                var detected: String? = null
                val address = if (resolver.provider) providerPlayback(script, item, preferred, updateOptions) { detected = it }
                    else resolveTrack(context, script, item, preferred, updateOptions)
                ensureActive()
                if (current == url) prepare(url, address, detected)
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

    private fun prepare(url: String, address: String, detected: String? = null) {
        val mp = MediaPlayer()
        player = mp
        mp.setAudioAttributes(attrs)
        mp.setOnPreparedListener {
            if (it !== player) return@setOnPreparedListener
            duration = it.duration.coerceAtLeast(0)
            ready = true
            toggle()
            refreshQuality(mp, address, detected)
            if (playing) song?.let { item ->
                rememberTrack(item) { it.copy(played = System.currentTimeMillis(), duration = duration) }
            }
        }
        attachPlaybackListeners(mp)
        try {
            if (url.startsWith("lx:")) mp.setDataSource(context, Uri.parse(address), mapOf("android-allow-cross-domain-redirect" to "0"))
            else mp.setDataSource(context, Uri.parse(address))
            mp.prepareAsync()
        } catch (e: Exception) {
            stop()
            error = "无法打开音频，请检查文件权限或在线地址"
        }
    }

    private fun refreshQuality(mp: MediaPlayer, address: String, detected: String?) {
        if (detected != null) {
            currentQuality = detected
            return
        }
        currentQuality = playbackQuality(mp, requestedQuality)
        scope.launch {
            val local = withContext(Dispatchers.IO) { localQuality(context, Uri.parse(address)) }
            if (local == null) delay(700)
            if (mp === player) currentQuality = local ?: playbackQuality(mp, requestedQuality)
        }
    }

    private fun attachPlaybackListeners(mp: MediaPlayer) {
        mp.setOnCompletionListener { if (it === player) skip(1, true) }
        mp.setOnErrorListener { failed, what, extra ->
            if (failed === player) {
                stop()
                error = "无法播放该音频 ($what / $extra)"
            }
            true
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
        switchingQuality = false
        val old = player
        player = null
        old?.release()
        audio.abandonAudioFocusRequest(focus)
        current = null
        currentQuality = "未知"
        requestedQuality = ""
        ready = false
        playing = false
        duration = 0
        position = 0
    }
}
