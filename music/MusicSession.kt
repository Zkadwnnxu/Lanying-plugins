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
    var downloading by mutableStateOf(false)
        private set

    var downloadProgress by mutableIntStateOf(-1)
        private set

    val canDownload = android.os.Process.is64Bit()
    var activeDownload by mutableStateOf<Song?>(null)
        private set
    var failedDownload by mutableStateOf<Song?>(null)
        private set
    var downloads by mutableStateOf(if (canDownload) prefs.getStringSet("downloads", emptySet()).orEmpty()
        .sortedWith { a, b -> b.compareTo(a) } else emptyList())
        private set
    private var downloadJob: Job? = null
    @Volatile private var downloadCall: okhttp3.Call? = null

    fun forgetDownload(record: String) {
        downloads = downloads - record
        prefs.edit().putStringSet("downloads", downloads.toSet()).apply()
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadCall?.cancel()
    }

    private var historyByTrack by mutableStateOf(mutableStateMapOf<String, TrackTiers>(), referentialEqualityPolicy())
    private var playbackHistory = historyByTrack
    private var awaitingProgress = false

    fun tiers(song: Song) = historyByTrack[song.url] ?: TrackTiers()

    private fun resetTiers() {
        cancelPendingResolution()
        historyByTrack = mutableStateMapOf()
        awaitingProgress = false
    }

    private fun noteOptions(song: Song, choices: List<String>) {
        if (choices.isNotEmpty()) historyByTrack[song.url] = tiers(song).copy(candidates = choices)
    }

    var pendingSave: AudioSave? = null

    suspend fun prepareSave(song: Song, tier: String): AudioSave {
        check(canDownload && !downloading)
        song.checkDownloadAllowed(tier)
        if (tier.isEmpty()) song.downloadAddress()?.let { return resolvedSave(song, it, "", "", null) }
        val source = resolverFor(song) ?: throw MusicResponseError("未找到这首歌对应的解析插件，请检查音乐源")
        val remaining = window.remaining(source.address, android.os.SystemClock.elapsedRealtime())
        if (remaining > 0) throw MusicResponseError("服务端限流，请在 $remaining 秒后重试")
        val snapshot = historyByTrack
        val script = scriptText(source)
        var returned = ""
        var detected: String? = null
        val update: (List<String>, String) -> Unit = { choices, value ->
            if (snapshot === historyByTrack) noteOptions(song, choices)
            returned = value
        }
        val url = try {
            if (source.provider) providerPlayback(script, song, tier, update, forDownload = true) { detected = it }
            else resolveTrack(context, script, song, tier, update)
        } catch (e: SourceLimited) {
            window.limit(e.source ?: source.address, e.seconds, android.os.SystemClock.elapsedRealtime())
            throw MusicResponseError("服务端限流，请在 ${e.seconds} 秒后重试")
        }
        if (snapshot !== historyByTrack) throw MusicResponseError("音源已切换，请重新选择音质")
        if (downloadTierMismatch(tier, returned, detected)) {
            val old = tiers(song)
            historyByTrack[song.url] = old.copy(downloadFailures = old.downloadFailures + tier)
        }
        return resolvedSave(song, url, tier, returned, detected)
    }

    fun download(save: AudioSave, target: Uri) {
        if (!canDownload || downloading) return
        val song = save.song
        val name = save.name
        downloadProgress = -1
        downloading = true
        activeDownload = song
        failedDownload = null
        downloadJob = scope.launch {
            var createdEmpty = false
            var complete = false
            try {
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()
                    // The picker uses ACTION_CREATE_DOCUMENT. Never remove a non-empty or unknown target.
                    createdEmpty = emptyDownloadTarget(context, target)
                    job.ensureActive()
                    downloadAudio(context, save.address, target, { downloadCall = it; job.ensureActive() }) {
                        job.ensureActive()
                        downloadProgress = it
                    }
                    complete = true
                }
            } catch (e: Exception) {
                // Cancellation may arrive after the output stream has already closed successfully.
                if (!complete) {
                    val cleaned = withContext(NonCancellable + Dispatchers.IO) {
                        cleanupDownload(createdEmpty, complete) {
                            android.provider.DocumentsContract.deleteDocument(context.contentResolver, target)
                        }
                    }
                    val hint = if (cleaned) "" else "，请检查保存位置是否有残留文件"
                    if (!isActive || e is CancellationException) {
                        android.widget.Toast.makeText(context, "下载已取消$hint", android.widget.Toast.LENGTH_LONG).show()
                        throw CancellationException("取消下载")
                    }
                    failedDownload = song
                    error = ((e as? MusicResponseError)?.reason ?: "下载失败，请检查网络和保存位置") + hint
                }
            } finally {
                downloadCall = null
                activeDownload = null
                downloading = false
            }
            if (complete) {
                downloads = (listOf("${System.currentTimeMillis()}|$name") + downloads).take(100)
                prefs.edit().putStringSet("downloads", downloads.toSet()).apply()
                android.widget.Toast.makeText(context, "音乐已保存", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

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
        val snapshot = historyByTrack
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
                if (snapshot !== historyByTrack) throw ScriptImportError("音源已切换，请重新选择音质")
                noteOptions(item, choices)
                if (value.isNotEmpty() && requested != value) {
                    val oldTiers = tiers(item)
                    historyByTrack[item.url] = oldTiers.copy(unavailable = oldTiers.unavailable + value)
                    throw ScriptImportError("音源不支持所选音质。")
                }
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
                if (player !== old || snapshot !== historyByTrack) return@launch
                next.setOnSeekCompleteListener(null)
                next.setOnPreparedListener(null)
                attachPlaybackListeners(next)
                if (playing) startAdjusted(next)
                player = next
                candidate = null
                old.release()
                position = target
                duration = next.duration.coerceAtLeast(0)
                playbackHistory = snapshot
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
                window.limit(e.source ?: resolver.address, e.seconds, android.os.SystemClock.elapsedRealtime())
                limited(e.source ?: resolver.address)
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
    var lyricSize by mutableIntStateOf(prefs.getInt("lyricSize", 0).coerceIn(-4, 8))
        private set
    fun resizeLyrics(delta: Int) {
        lyricSize = (lyricSize + delta).coerceIn(-4, 8)
        prefs.edit().putInt("lyricSize", lyricSize).apply()
    }

    var sleepUntil by mutableLongStateOf(0L)
        private set
    private var timer: Job? = null
    fun sleepAfter(minutes: Int) {
        timer?.cancel()
        sleepUntil = if (minutes > 0) android.os.SystemClock.elapsedRealtime() + minutes * 60000L else 0L
        if (minutes > 0) timer = scope.launch {
            while (true) {
                val left = sleepUntil - android.os.SystemClock.elapsedRealtime()
                if (left <= 0) break
                delay(left.coerceAtMost(1000))
            }
            sleepUntil = 0L
            stop()
        }
    }

    private var checkpoint: Job? = null
    private fun savePosition() {
        val id = current ?: return
        if (!ready) return
        val ms = bookmarkPosition(position, duration)
        prefs.edit().putString("resumeId", providerKey(id)).putInt("resumeMs", ms).apply()
    }
    fun bookmark(item: Song) = if (prefs.getString("resumeId", "") == providerKey(item.url))
        prefs.getInt("resumeMs", 0) else 0

    var mode by mutableIntStateOf(prefs.getInt("mode", 0).coerceIn(0, 3))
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
        if (switchingQuality) {
            resolving?.cancel()
            resolving = null
            switchingQuality = false
        } else if (!ready && current != null) stop()
    }

    fun selectPlatform(item: MusicSource, platform: String) {
        val profile = requireNotNull(item.script)
        require(platform in profile.platforms)
        if (selected != item.address || profile.active != platform) cancelPendingResolution()
        if (profile.active != platform) resetTiers()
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
        val link = prefs.getString("pendingSubscription", null)
        val resolver = prefs.getString("pendingResolver", null)
        if (link.isNullOrBlank() && resolver.isNullOrBlank()) return
        scope.launch {
            val retired = prefs.getString("retiredPreset", null)
            val oldSubscription = prefs.getString("retiredSubscription", null)
            val previous = sources.filter { item ->
                val profile = item.script ?: return@filter false
                scriptKey(item.address) == retired || (profile.subscription.isNotEmpty() &&
                    scriptKey(profile.subscription) == oldSubscription)
            }
            if (previous.isNotEmpty()) {
                sources = sources.filterNot { it in previous }
                if (previous.any { selected == it.address }) select("")
                prefs.edit().putString("sources", JSONArray(sources.map { it.json() }).toString()).apply()
                withContext(Dispatchers.IO) { previous.forEach { scriptFile(it.address).delete() } }
            }
            prefs.edit().remove("retiredPreset").remove("retiredSubscription").apply()
            val issues = mutableListOf<String>()
            if (!resolver.isNullOrBlank()) try {
                val direct = scriptDownloadLink(resolver)
                if (sources.none { it.address == direct && it.script != null && !it.provider }) {
                    val text = withContext(Dispatchers.IO) { checkScriptText(downloadSource(direct)) }
                    val item = inspectMusicScript(text, direct)
                    require(!item.provider)
                    registerScript(item, text, activate = false)
                }
                prefs.edit().remove("pendingResolver").apply()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { issues.add("解析插件导入失败（${e.javaClass.simpleName}）") }
            if (!link.isNullOrBlank()) try {
                val report = subscribe(link, selectFirst = selected.isEmpty(), preset = true)
                if (prefs.contains("pendingSubscription")) issues.add(report)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { issues.add("音乐订阅导入失败（${e.javaClass.simpleName}）") }
            if (issues.isNotEmpty()) error = issues.joinToString("；") + "，下次启动重试。"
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
        resetTiers()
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
            resetTiers()
            scriptFile(id).delete()
        }
        val urls = (next + streamed).mapTo(hashSetOf()) { it.url }
        if (current != null && current !in urls) stop()
        queue = queue.filter { it in urls }
        library = next
        val nextSelection = when {
            source == null -> LOCAL
            items.isNotEmpty() -> id
            selected == id -> ""
            else -> selected
        }
        if (nextSelection != selected) cancelPendingResolution()
        selected = nextSelection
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
        mode = (mode + 1) % playbackModes.size
        android.widget.Toast.makeText(context, playbackModes[mode], android.widget.Toast.LENGTH_SHORT).show()
        prefs.edit().putInt("mode", mode).apply()
    }

    var catalogRevision by mutableIntStateOf(0)
        private set

    fun catalog(): MusicCatalog {
        val currentSource = source?.takeIf { it.provider }
            ?: return MusicCatalog(catalogPlatform, window, "catalog:$catalogPlatform")
        return MusicCatalog(catalogPlatform, window, currentSource.address) { job -> providerCall(context, scriptText(currentSource), job) }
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
                val text = withContext(Dispatchers.IO) { checkScriptText(providerDownload(entry.url)) }
                val info = providerCall(context, text, JSONObject().put("action","inspect"))
                val id = "mf" + providerKey(entry.url)
                val profile = ScriptInfo(info.optString("version").ifBlank { entry.version }.take(32), listOf(id), id, link)
                val name = existing?.name ?: if (sourceNameAvailable(sources, entry.url, entry.name)) entry.name
                    else "${entry.name} · ${id.takeLast(4)}"
                registerScript(MusicSource(entry.url, name, false, profile), text, activate = false)
                if (first == null) first = entry.url
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                failed.add("${entry.name}（${(e as? ScriptImportError)?.message ?: if (e is java.io.IOException) networkReason(e) else "插件格式异常"}）")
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

    private val choicesByProvider = mutableStateMapOf<String, String>()

    fun binding(provider: MusicSource): MusicSource? {
        val key = "resolver:" + providerKey(provider.address)
        val id = choicesByProvider[key] ?: prefs.getString(key, "")
        return sources.firstOrNull { !it.provider && it.script != null && it.address == id }
    }

    fun bind(provider: MusicSource, resolver: MusicSource?) {
        val key = "resolver:" + providerKey(provider.address)
        val id = resolver?.address.orEmpty()
        resetTiers()
        choicesByProvider[key] = id
        prefs.edit().putString(key, id).apply()
    }

    private suspend fun providerPlayback(script: String, item: Song, preferred: String, onOptions: (List<String>, String) -> Unit, forDownload: Boolean = false, onDetected: (String) -> Unit): String {
        val bound = resolverFor(item)?.let { binding(it) }
        val candidates = if (bound == null) sources.filterNot { it.provider } else listOf(bound)
        val job = JSONObject().put("action","play").put("bound", bound != null).put("entity",JSONObject(item.identifiers.getValue("entity")))
            .put("quality", preferred).put("direct", true)
            .put("lxPlatforms", JSONArray(candidates.flatMap { it.script?.platforms.orEmpty() }.distinct()))
        val result = providerCall(context, script, job)
        val prepared = result.optJSONObject("prepared")
        if (prepared != null) {
            val platform = prepared.getString("source")
            val lx = candidates.firstOrNull { it.script?.active == platform }
                ?: candidates.firstOrNull { platform in it.script?.platforms.orEmpty() }
            if (lx != null) {
                val wait = window.remaining(lx.address, android.os.SystemClock.elapsedRealtime())
                if (wait > 0) throw SourceLimited(wait, lx.address)
                val allowed = providerOptions(result.optJSONArray("options"))
                val track = JSONObject().put("source", platform).put("allowed", JSONArray(allowed))
                    .put("musicInfo", prepared.getJSONObject("musicInfo")).put("preferred", preferred)
                return try {
                    runWorker(context, scriptText(lx), track, onOptions)
                } catch (e: SourceLimited) {
                    throw SourceLimited(e.seconds, lx.address)
                }
            }
            throw ScriptImportError("插件只提供解析参数，缺少支持${platformLabel(platform)}的 LX 音源。")
        }
        val reported = reportedQuality(if (forDownload) "" else preferred, result.optString("reported"))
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
        nextOverride = null
        queueResolver = resolver
        streamed = items.filter { it.url.startsWith("lx:") }
        queue = items.map { it.url }.distinct()
        val saved = bookmark(item)
        play(item.url, saved)
    }

    private var nextOverride: String? = null

    fun enqueueNext(item: Song) {
        val active = current
        if (active == null) {
            start(item, listOf(item))
            return
        }
        if (active == item.url) return
        if (item.url.startsWith("lx:") && streamed.none { it.url == item.url }) streamed = streamed + item
        queue = insertNext(queue, active, item.url)
        nextOverride = item.url
        android.widget.Toast.makeText(context, "已设为下一首", android.widget.Toast.LENGTH_SHORT).show()
    }

    fun clearQueue() {
        stop()
        sleepAfter(0)
        queue = emptyList()
        streamed = emptyList()
        nextOverride = null
        queueResolver = null
    }

    fun moveQueued(url: String, step: Int) {
        nextOverride = null
        queue = moveQueueItem(queue, url, step)
    }

    fun removeQueued(url: String) {
        val index = queue.indexOf(url)
        if (index < 0) return
        if (url == nextOverride) nextOverride = null
        queue = queue - url
        streamed = streamed.filterNot { it.url == url }
        if (url == current) {
            if (playing && queue.isNotEmpty()) play(queue[index % queue.size]) else stop()
        }
    }

    fun skip(step: Int, automatic: Boolean = false) {
        if (queue.isEmpty()) return
        val target = nextTrack(queue, current, step, mode, automatic, nextOverride)
        if (target == null) stop() else play(target)
    }

    private var resumeAt = 0
    private fun play(url: String, saved: Int = 0) {
        stop()
        nextOverride = null
        resumeAt = saved
        error = null
        current = url
        playbackHistory = historyByTrack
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
                    if (playbackHistory === historyByTrack) noteOptions(item, choices)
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
                window.limit(e.source ?: resolver.address, e.seconds, android.os.SystemClock.elapsedRealtime())
                limited(e.source ?: resolver.address)
            }
            catch (e: Exception) {
                stop()
                error = when (e) {
                    is ScriptImportError -> e.message
                    is java.io.IOException, is IllegalArgumentException -> "播放解析失败，${networkReason(e)}。"
                    is org.json.JSONException -> "播放解析失败，音源返回的数据格式不正确。"
                    else -> "播放解析失败，请检查音源或网络。"
                }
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
            val offset = bookmarkPosition(resumeAt, duration)
            if (offset > 0) seek(offset)
            toggle()
            refreshQuality(mp, address, detected)
            if (playing) song?.let { item ->
                rememberTrack(item) { it.copy(played = System.currentTimeMillis(), duration = duration.takeIf { ms -> ms > 0 } ?: it.duration) }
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
        awaitingProgress = true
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
        mp.setOnCompletionListener {
            if (it === player) {
                position = 0
                skip(1, true)
            }
        }
        mp.setOnErrorListener { failed, what, extra ->
            if (failed === player) {
                stop()
                error = "无法播放该音频 ($what / $extra)"
            }
            true
        }
    }

    var speed by mutableStateOf(1f)
        private set
    var semitones by mutableIntStateOf(0)
        private set

    private fun startAdjusted(mp: MediaPlayer) {
        mp.start()
        adjust(speed, semitones, mp)
    }

    fun adjust(rate: Float, steps: Int, target: MediaPlayer? = player) {
        if (rate !in 0.5f..2f || steps !in -12..12) return
        try {
            if (target != null && target.isPlaying) {
                target.playbackParams = android.media.PlaybackParams().setSpeed(rate)
                    .setPitch(Math.pow(2.0, steps / 12.0).toFloat())
            }
            speed = rate
            semitones = steps
        } catch (_: IllegalArgumentException) {
            error = "设备不支持该倍速或音调"
        } catch (_: IllegalStateException) {
            error = "播放器尚未准备好"
        }
    }

    suspend fun extra(item: Song, video: Boolean, cursor: String): JSONObject {
        val source = resolverFor(item)?.takeIf { it.provider }
            ?: throw ScriptImportError("当前歌曲没有关联音乐插件，请从音乐插件的搜索结果进入")
        val job = JSONObject().put("action", if (video) "video" else "comments")
            .put("entity", JSONObject(item.identifiers.getValue("entity"))).put("cursor", cursor)
        val result = providerCall(context, scriptText(source), job)
        if (result.optBoolean("unsupported")) throw ScriptImportError(if (video) "该插件不支持 MV" else "该插件不支持评论")
        if (video) {
            val raw = result.optString("url")
            if (raw.isBlank()) throw ScriptImportError("这首歌暂无 MV")
            result.put("url", withContext(Dispatchers.IO) { checkedPlaybackUrl(lxEndpoint(raw)) })
        }
        return result
    }

    fun toggle() {
        val mp = player ?: return
        if (!ready) return
        if (playing) pause()
        else if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            startAdjusted(mp)
            playing = true
            checkpoint?.cancel()
            checkpoint = scope.launch {
                while (playing) {
                    delay(5000)
                    tick()
                    savePosition()
                }
            }
        } else error = "暂时无法获取音频焦点"
    }

    private fun pause() {
        checkpoint?.cancel()
        if (playing) {
            tick()
            player?.pause()
            savePosition()
        }
        playing = false
        audio.abandonAudioFocusRequest(focus)
    }

    fun tick() {
        if (!playing) return
        val mp = player ?: return
        val previous = position
        position = mp.currentPosition
        if (!awaitingProgress || playbackHistory !== historyByTrack || position <= previous || !mp.isPlaying) return
        val track = song ?: return
        val actual = actualTier(currentQuality) ?: return
        historyByTrack[track.url] = tiers(track).observed(requestedQuality, actual)
        awaitingProgress = false
    }
    fun seek(ms: Int) {
        if (!ready || duration == 0) return
        position = ms.coerceIn(0, duration)
        player?.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
        savePosition()
    }

    fun stop() {
        checkpoint?.cancel()
        savePosition()
        resolving?.cancel()
        resolving = null
        switchingQuality = false
        val old = player
        player = null
        old?.release()
        audio.abandonAudioFocusRequest(focus)
        current = null
        awaitingProgress = false
        currentQuality = "未知"
        requestedQuality = ""
        ready = false
        playing = false
        duration = 0
        position = 0
    }
}

internal fun moveQueueItem(queue: List<String>, url: String, step: Int): List<String> {
    val index = queue.indexOf(url)
    val target = index + step
    if (index < 0 || target !in queue.indices) return queue
    return queue.toMutableList().apply { add(target, removeAt(index)) }
}

internal val playbackModes = listOf("列表循环", "单曲循环", "随机播放", "顺序播放")

internal fun bookmarkPosition(position: Int, duration: Int) =
    if (position >= 1000 && position < duration - 2000) position else 0

internal fun insertNext(queue: List<String>, active: String, url: String): List<String> {
    if (url == active || active !in queue) return queue
    return (queue - url).toMutableList().apply { add(indexOf(active) + 1, url) }
}

internal fun nextTrack(queue: List<String>, current: String?, step: Int, mode: Int,
    automatic: Boolean, requested: String?): String? {
    if (queue.isEmpty()) return null
    if (step > 0 && requested != null && requested in queue && requested != current) return requested
    if (current !in queue) return if (step < 0) queue.last() else queue.first()
    if (automatic && mode == 1) return current
    if (mode == 2 && queue.size > 1) return queue.filterNot { it == current }.random()
    val index = queue.indexOf(current) + step
    if (automatic && mode == 3 && index >= queue.size) return null
    return queue[Math.floorMod(index, queue.size)]
}
