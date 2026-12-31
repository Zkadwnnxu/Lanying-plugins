package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import com.github.tvbox.osc.mobile.extension.SettingsEntry
import com.github.tvbox.osc.mobile.extension.ExtensionPage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import com.github.tvbox.osc.mobile.extension.ExtensionRegistry
import com.github.tvbox.osc.mobile.extension.MobileExtension
import com.github.tvbox.osc.mobile.extension.NavTab
import com.github.tvbox.osc.mobile.extension.RootOverlay
import kotlinx.coroutines.*
import java.io.File

class PluginEntry : MobileExtension {
    private var session: MusicSession? = null
    private fun music(context: Context) = session ?: MusicSession(context.applicationContext).also { session = it }

    @Composable
    private fun musicWithPreset(): MusicSession {
        val player = music(LocalContext.current)
        LaunchedEffect(player) { player.importPreset() }
        return player
    }

    override fun register(registry: ExtensionRegistry) {
        registry.navTab(NavTab("music.main", "音乐", Icons.Outlined.MusicNote, Icons.Rounded.MusicNote, 45) {
            MusicPage(musicWithPreset())
        }.apply { hideNavigation = { true } })
        registry.settingsEntry(SettingsEntry(
            id = "music.sources", group = "内容源", title = "音乐配置",
            icon = Icons.Rounded.MusicNote, iconColor = Color(0xFF8B5CF6),
            value = { session?.sourceName ?: "全部音乐" },
            onClick = { it.openPage("music.sources") }
        ))
        registry.page(ExtensionPage("music.sources", wallpaper = false) { back ->
            val s = musicWithPreset()
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()
                        .widthIn(max = 680.dp).padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(back) { Icon(Icons.Rounded.ArrowBack, "返回") }
                            Text("音乐配置", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                        Sources(s, close = back)
                    }
                }
            }
        })
        registry.rootOverlay(RootOverlay { ctx ->
            val s = music(LocalContext.current)
            val song = s.song
            if (!ctx.hidden && !s.onPage && song != null) {
                var expanded by remember { mutableStateOf(false) }
                var interaction by remember { mutableIntStateOf(0) }
                LaunchedEffect(expanded, interaction) {
                    if (expanded) { delay(6000); expanded = false }
                }
                Box(Modifier.fillMaxSize().padding(bottom = ctx.navInset + 10.dp, start = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.BottomEnd) {
                    if (!expanded) {
                        FilledIconButton({ expanded = true }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.MusicNote, "展开音乐控制")
                        }
                    } else Surface(onClick = { ctx.openTab("music.main") }, shape = RoundedCornerShape(24.dp),
                        shadowElevation = 6.dp, modifier = Modifier.widthIn(max = 328.dp)) {
                        Row(Modifier.height(52.dp).padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(song, Modifier.size(32.dp))
                            Text(song.title, Modifier.weight(1f).padding(horizontal = 6.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                            IconButton({ interaction++; s.skip(-1) }) { Icon(Icons.Rounded.SkipPrevious, "上一首") }
                            PlayButton(s) { interaction++ }
                            IconButton({ interaction++; s.skip(1) }) { Icon(Icons.Rounded.SkipNext, "下一首") }
                            IconButton(s::stop) { Icon(Icons.Rounded.Close, "停止") }
                        }
                    }
                }
            }
        })
    }
}

private fun time(ms: Int) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
internal fun Cover(song: Song?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(16))) {
        val scheme = MaterialTheme.colorScheme
        val colors = listOf(scheme.primary, scheme.tertiary, scheme.primaryContainer)
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(colors))
            val w = size.minDimension
            val c = Offset(w * .67f, w * .42f)
            drawCircle(scheme.onSurface.copy(.62f), w * .48f, c)
            repeat(23) { drawCircle(scheme.onPrimary.copy(.14f), w * (.18f + .013f * it), c, style = Stroke(w * .002f)) }
            drawCircle(Brush.linearGradient(colors.reversed()), w * .16f, c)
            drawCircle(scheme.onPrimary, w * .025f, c)
            repeat(5) { i ->
                val y = w * (.67f + i * .04f)
                val path = Path().apply {
                    moveTo(0f, y)
                    cubicTo(w * .35f, y - w * .38f, w * .47f, y + w * .55f, w, y - w * .06f)
                }
                drawPath(path, scheme.onPrimary.copy(.8f), style = Stroke(w * .008f))
            }
        }
        song?.cover?.takeIf { it.isNotBlank() }?.let {
            AsyncImage(if (it.startsWith("/")) File(it) else it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
internal fun Labels(song: Song) {
    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
    Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = LocalContentColor.current.copy(.68f))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackLabels(s: MusicSession, song: Song) {
    val sizes = remember(song.identifiers) { song.tierSizes() }
    val played = s.tiers(song).played
    val currentTier = if (song.url == s.current) actualTier(s.currentQuality)?.takeIf { it in played } else null
    val shown = currentTier?.let { listOf(it) } ?: qualityLabels.keys.filter { it in played }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(song.title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold)
        if (remember(song.identifiers) { song.hasMv }) Text("MV", Modifier.padding(start = 4.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 5.dp),
            color = MaterialTheme.colorScheme.onPrimary, fontSize = 10.sp, lineHeight = 15.sp)
    }
    Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = LocalContentColor.current.copy(.68f))
    val platformName = song.platform?.let { playbackLabel(it, s.sources) }
    if (shown.isNotEmpty() || platformName != null) {
        val tint = MaterialTheme.colorScheme.primary
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            shown.forEach { key ->
                val size = sizes[key]?.takeIf { shown.size == 1 }
                Text(listOfNotNull(tierBadge(key), size).joinToString(" · "),
                    Modifier.background(tint.copy(.09f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                    color = tint, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1)
            }
            if (platformName != null) Text(platformName,
                Modifier.widthIn(max = 104.dp).background(tint, CircleShape).padding(horizontal = 6.dp),
                color = MaterialTheme.colorScheme.onPrimary, fontSize = 10.sp, lineHeight = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PlayButton(s: MusicSession, onAction: () -> Unit = {}) {
    FilledIconButton({
        onAction()
        if (s.current == null) s.visible.firstOrNull()?.let { s.start(it, s.visible) } else s.toggle()
    }, enabled = s.ready || (s.current == null && s.visible.isNotEmpty()), modifier = Modifier.size(48.dp)) {
        if (s.current != null && !s.ready) CircularProgressIndicator(Modifier.size(20.dp))
        else Icon(if (s.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.playing) "暂停" else "播放")
    }
}

@Composable
internal fun DownloadButton(s: MusicSession, song: Song, menuItem: Boolean = false, afterLaunch: () -> Unit = {}) {
    if (!s.canDownload || (song.platform == null && remember(song) { downloadName(song, true) == null })) return
    val save = LocalSaveAudio.current
    val launch = { save(song); afterLaunch() }
    val icon: @Composable () -> Unit = {
        if (s.activeDownload?.url == song.url) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else Icon(Icons.Rounded.Download, "下载音乐", Modifier.size(21.dp))
    }
    if (menuItem) DropdownMenuItem(text = { Text("下载音乐") }, leadingIcon = icon,
        enabled = !s.downloading, onClick = launch)
    else IconButton(enabled = !s.downloading, onClick = launch, content = icon)
}

@Composable
private fun MusicBar(s: MusicSession, song: Song, queue: () -> Unit) {
    var panel by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val mv = remember(song) { song.hasMv }
    LaunchedEffect(song.url) { if (!mv && panel == "MV") panel = "" }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(s.playing, panel) {
        while (s.playing) { s.tick(); delay(if (panel == "歌词") 80L else 350L) }
    }
    val accent = colors.primary
    Surface(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
        shape = RoundedCornerShape(21.dp), color = colors.surfaceContainer,
        shadowElevation = 7.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 822.dp
            val length = s.duration.takeIf { it > 0 } ?: song.duration
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).zIndex(1f)) { SeekBar(s, compact = true) }
            if (wide) Row(Modifier.align(Alignment.TopEnd).padding(end = 24.dp, top = 15.dp)) {
                Text(time(s.position), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = accent)
                Text("/" + durationText(length), fontSize = 10.sp, lineHeight = 12.sp, color = colors.onSurfaceVariant)
            }
            CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                Row(Modifier.fillMaxWidth().height(if (wide) 86.dp else 72.dp).padding(start = 14.dp, end = 12.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f, fill = false).clickable(onClickLabel = "展开播放器") { panel = "歌词" },
                            verticalAlignment = Alignment.CenterVertically) {
                            Cover(song, Modifier.size(if (wide) 52.dp else 38.dp))
                            Column(Modifier.weight(1f, fill = false).padding(horizontal = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(song.title, Modifier.weight(1f, fill = false), maxLines = 1, fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold, overflow = TextOverflow.Ellipsis)
                                    val sourceLabel = when (val platform = song.platform) {
                                        null -> if (song.url.startsWith("http")) "在线" else "本地"
                                        else -> playbackLabel(platform, s.sources)
                                    }
                                    if (wide && sourceLabel != null) Text(sourceLabel,
                                        Modifier.padding(start = 6.dp).widthIn(max = 96.dp).background(accent.copy(.09f), CircleShape)
                                            .border(0.5.dp, accent.copy(.45f), CircleShape).padding(6.dp, 1.dp),
                                        color = accent, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1)
                                }
                                Text(song.artist.ifBlank { song.album }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (mv && wide) IconButton({ panel = "MV" }) {
                            Icon(Icons.Rounded.SmartDisplay, "MV", Modifier.size(20.dp), tint = accent)
                        }
                    }
                    if (wide) PlaybackMode(s, Modifier.width(40.dp))
                    IconButton({ s.skip(-1) }) { Icon(Icons.Rounded.SkipPrevious, "上一首", Modifier.size(21.dp)) }
                    Box(Modifier.shadow(6.dp, CircleShape)) { PlayButton(s) }
                    IconButton({ s.skip(1) }) { Icon(Icons.Rounded.SkipNext, "下一首", Modifier.size(21.dp)) }
                    if (wide) {
                        IconButton({ panel = "歌词" }, Modifier.width(40.dp)) { Icon(Icons.Rounded.Lyrics, "歌词", Modifier.size(18.dp)) }
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically) {
                            QualityMenu(s, compact = true, tint = accent)
                            IconButton({ panel = "升降调" }, Modifier.width(40.dp)) {
                                Icon(Icons.Rounded.MusicNote, "升降调", Modifier.size(19.dp),
                                    tint = if (s.semitones != 0) accent else colors.onSurfaceVariant)
                            }
                            IconButton({ panel = "播放速度" }, Modifier.width(40.dp)) {
                                Icon(Icons.Rounded.Speed, "播放速度", Modifier.size(19.dp),
                                    tint = if (s.speed != 1f) accent else colors.onSurfaceVariant)
                            }
                            DownloadButton(s, song)
                            IconButton({ panel = "评论" }, Modifier.width(40.dp)) {
                                Icon(Icons.Rounded.ChatBubbleOutline, "评论", Modifier.size(17.dp))
                            }
                            IconButton(queue, Modifier.width(40.dp)) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列", Modifier.size(20.dp)) }
                        }
                    } else QualityMenu(s, trigger = { badge, openQuality ->
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "更多播放选项") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("切换音质") }, trailingIcon = { Text(badge) },
                                enabled = s.ready && !s.switchingQuality,
                                onClick = { menu = false; openQuality() })
                            DownloadButton(s, song, menuItem = true, afterLaunch = { menu = false })
                            listOfNotNull("歌词", if (mv) "MV" else null,
                                "评论", "倍速与升降调", "播放队列", "切换播放模式").forEach { title ->
                                DropdownMenuItem(text = { Text(title) }, onClick = {
                                    menu = false
                                    when (title) {
                                        "播放队列" -> queue()
                                        "切换播放模式" -> s.cycle()
                                        else -> panel = title
                                    }
                                })
                            }
                        }
                    })
                }
            }
        }
    }
    if (panel == "歌词") androidx.compose.ui.window.Dialog(onDismissRequest = { panel = "" },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Player(s, song, { panel = ""; queue() }) { panel = "" }
    } else if (panel.isNotEmpty()) key(song.url) { MusicExtras(s, song, panel) { panel = "" } }
}

private fun durationText(ms: Int) = if (ms >= 1000) time(ms) else "--:--"

@Composable
internal fun PlayerPanel(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.CenterEnd) {
            val wide = maxWidth >= 680.dp
            Box(Modifier.fillMaxSize().pointerInput(close) { detectTapGestures { close() } })
            Surface(Modifier.padding(if (wide) 14.dp else 0.dp).widthIn(max = if (wide) 480.dp else maxWidth)
                .fillMaxSize(), shape = RoundedCornerShape(if (wide) 24.dp else 0.dp),
                color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), content = content)
            }
        }
    }
}

@Composable
private fun QueuePanel(s: MusicSession, close: () -> Unit) {
    val songs = s.queueSongs
    val colors = MaterialTheme.colorScheme
    PlayerPanel(close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("播放队列", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("  ${songs.size} 首", Modifier.weight(1f), color = colors.onSurfaceVariant)
            var confirm by remember { mutableStateOf(false) }
            IconButton({ confirm = true }, enabled = songs.isNotEmpty()) { Icon(Icons.Rounded.DeleteSweep, "清空播放队列") }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                title = { Text("清空播放队列？") }, text = { Text("将停止播放，保留曲库和收藏。") },
                confirmButton = { TextButton({ s.clearQueue(); confirm = false; close() }) { Text("清空") } },
                dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
            IconButton(close) { Icon(Icons.Rounded.Close, "关闭队列") }
        }
        s.song?.let { song ->
            Surface(shape = RoundedCornerShape(16.dp), color = colors.primaryContainer.copy(.55f)) {
                Column {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(song, Modifier.size(54.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(if (s.playing) "正在播放" else "当前歌曲", color = colors.primary,
                                style = MaterialTheme.typography.labelSmall)
                            Labels(song)
                        }
                        PlayButton(s)
                    }
                    LinearProgressIndicator(progress = { s.position.toFloat() / s.duration.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth().height(3.dp))
                }
            }
        }
        if (songs.isEmpty()) Text("队列为空", Modifier.padding(vertical = 24.dp), color = colors.onSurfaceVariant)
        val state = rememberLazyListState(initialFirstVisibleItemIndex = s.queue.indexOf(s.current).coerceAtLeast(0))
        val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 455
        val remote = com.github.tvbox.osc.mobile.BuildConfig.LANYING_TV || !android.os.Process.is64Bit()
        LazyColumn(Modifier.padding(top = 10.dp), state = state) {
            itemsIndexed(songs, key = { _, item -> item.url }) { index, item ->
                val selected = item.url == s.current
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (selected) colors.primary.copy(.08f) else Color.Transparent)
                    .padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!remote && songs.size > 1) DragHandle(s, item, state)
                    else Text(if (selected) "♪" else "${index + 1}", Modifier.width(26.dp), textAlign = TextAlign.Center,
                        color = if (selected) colors.primary else colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    Row(Modifier.weight(1f).clickable { if (selected) s.toggle() else s.start(item, songs) },
                        verticalAlignment = Alignment.CenterVertically) {
                        Cover(item, Modifier.size(38.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) { Labels(item) }
                        if (!narrow) Text(durationText(if (selected && s.duration > 0) s.duration else item.duration),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    if (narrow) DownloadButton(s, item)
                    if (narrow) Box {
                        var editing by remember { mutableStateOf(false) }
                        IconButton({ editing = true }) { Icon(Icons.Rounded.MoreVert, "调整顺序和更多操作") }
                        DropdownMenu(editing, { editing = false }) {
                            listOf(-1, 1).forEach { step ->
                                DropdownMenuItem(text = { Text(if (step < 0) "上移" else "下移") },
                                    enabled = index + step in songs.indices,
                                    onClick = { editing = false; s.moveQueued(item.url, step) })
                            }
                            DropdownMenuItem(text = { Text(if (item.favorite) "取消收藏" else "收藏") },
                                onClick = { editing = false; s.favorite(item) })
                        }
                    } else {
                        Heart(s, item)
                        DownloadButton(s, item)
                        if (remote) IconButton({ s.moveQueued(item.url, -1) }, Modifier.width(36.dp), enabled = index > 0) {
                            Icon(Icons.Rounded.KeyboardArrowUp, "上移")
                        }
                        if (remote) IconButton({ s.moveQueued(item.url, 1) }, Modifier.width(36.dp), enabled = index < songs.lastIndex) {
                            Icon(Icons.Rounded.KeyboardArrowDown, "下移")
                        }
                    }
                    IconButton({ s.removeQueued(item.url) }, Modifier.width(40.dp)) {
                        Icon(Icons.Rounded.Close, "从队列移除", Modifier.size(19.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicExtras(s: MusicSession, song: Song, panel: String, close: () -> Unit) {
    var cursor by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var problem by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val video = panel == "MV"
    val tuning = panel in listOf("倍速与升降调", "升降调", "播放速度")
    LaunchedEffect(cursor, attempt) {
        if (!tuning) {
            result = null
            problem = ""
            try {
                result = s.extra(song, video, cursor)
                if (video && s.playing && s.current == song.url) s.toggle()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = (e as? ScriptImportError)?.message ?: "加载失败，请检查网络或插件"
            }
        }
    }
    val content: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(panel, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(close) { Icon(Icons.Rounded.Close, "关闭") }
        }
        if (!tuning && !video) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(.42f), RoundedCornerShape(16.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Cover(song, Modifier.size(48.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) { Labels(song) }
            }
        }
        val data = result
        when {
            tuning -> Column(Modifier.verticalScroll(rememberScrollState())) {
                if (panel != "升降调") {
                    Text("播放速度  ${s.speed}×")
                    Slider(s.speed, { s.adjust(Math.round(it * 20) / 20f, s.semitones) },
                        modifier = Modifier.sliderNavigation(), valueRange = 0.5f..2f, steps = 29)
                }
                if (panel != "播放速度") {
                    Text("升降调  ${s.semitones} 半音")
                    Slider(s.semitones.toFloat(), { s.adjust(s.speed, Math.round(it)) },
                        modifier = Modifier.sliderNavigation(), valueRange = -12f..12f, steps = 23)
                }
                TextButton({ s.adjust(if (panel == "升降调") s.speed else 1f, if (panel == "播放速度") s.semitones else 0) }) {
                    Text("恢复默认")
                }
            }
            problem.isNotEmpty() -> {
                Text(problem)
                TextButton({ attempt++ }) { Text("重试") }
            }
            data == null -> CircularProgressIndicator()
            video -> {
                val view = remember { mutableStateOf<android.widget.VideoView?>(null) }
                DisposableEffect(Unit) { onDispose { view.value?.stopPlayback() } }
                androidx.compose.ui.viewinterop.AndroidView(factory = { context ->
                    android.widget.VideoView(context).apply {
                        view.value = this
                        setMediaController(android.widget.MediaController(context))
                        setOnErrorListener { _, _, _ -> problem = "MV 无法播放，请检查视频链接或格式"; true }
                        setVideoURI(android.net.Uri.parse(data.getString("url")), mapOf("android-allow-cross-domain-redirect" to "0"))
                        start()
                    }
                }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            }
            else -> key(cursor) {
                val rows = data.optJSONArray("rows") ?: org.json.JSONArray()
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (rows.length() == 0) Text("暂无评论")
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        HorizontalDivider(Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(.45f))
                        Text(row.optString("author"), color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium)
                        Text(row.optString("text"), Modifier.padding(bottom = 14.dp))
                    }
                    val next = data.optString("cursor")
                    if (next.isNotBlank() && next != cursor) TextButton({ cursor = next }) { Text("下一页") }
                    if (cursor.isNotEmpty()) TextButton({ cursor = "" }) { Text("返回首条") }
                }
            }
        }
    }
    if (!video && !tuning) PlayerPanel(close, content)
    else androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 4.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), content = content)
        }
    }
}

@Composable
private fun TierIcon(key: String, tint: Color) {
    val bars = when (key) {
        "128k" -> 3
        "192k" -> 4
        "320k" -> 5
        "flac" -> 6
        "flac24bit" -> 7
        "atmos" -> 8
        "dolby" -> 9
        else -> 10
    }
    Canvas(Modifier.size(15.dp)) {
        val step = size.width / bars
        repeat(bars) { i ->
            val x = step * (i + .5f)
            val h = size.height * (.14f + .09f * ((3 * i + 1) % 4))
            drawLine(tint, Offset(x, center.y - h), Offset(x, center.y + h),
                strokeWidth = minOf(step * .6f, 1.6.dp.toPx()), cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun QualityMenu(
    s: MusicSession, compact: Boolean = false, tint: Color = MaterialTheme.colorScheme.primary,
    trigger: (@Composable (String, () -> Unit) -> Unit)? = null
) {
    val song = s.song
    val history = song?.let { s.tiers(it) } ?: TrackTiers()
    val choices = history.options(remember(song) { song?.availableTiers().orEmpty() }, download = false)
        .filter { it in s.options }
    val selectable = choices.isNotEmpty()
    var menu by remember(s.current) { mutableStateOf(false) }
    Box {
        val estimate = estimatedTier(s.currentQuality, s.ready)
        val quality = when {
            estimate != null -> qualityLabels.getValue(estimate)
            s.currentQuality.startsWith("请求 ") || s.currentQuality == "未知" ->
                if (s.song?.url?.endsWith(".wav", true) == true) "WAV" else "未识别"
            else -> s.currentQuality
        }
        val active = actualTier(quality)
        val sizes = remember(s.song?.identifiers) { s.song?.tierSizes().orEmpty() }
        val label = active?.let(::tierBadge) ?: when {
            quality == "未识别" -> "—"
            quality == "无损（位深未知）" -> "无损"
            quality.endsWith(" kbps") -> quality.removeSuffix(" kbps") + "K"
            else -> quality
        }
        val badge = if (estimate != null) "≈$label" else label
        if (trigger != null) trigger(badge) { menu = true }
        else Box(Modifier.height(48.dp).widthIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !s.switchingQuality && s.ready, onClickLabel = "切换音质") { menu = true },
            contentAlignment = Alignment.Center) {
            if (s.switchingQuality) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else Row(Modifier.background(tint.copy(.10f), RoundedCornerShape(6.dp))
                .padding(horizontal = 5.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                if (active != null) TierIcon(active, tint)
                else Icon(Icons.Rounded.GraphicEq, "音质", Modifier.size(15.dp), tint)
                Spacer(Modifier.width(3.dp))
                Text(badge,
                    color = tint, fontSize = if (compact) 10.sp else 11.sp, lineHeight = 14.sp,
                    maxLines = 1, fontWeight = FontWeight.Bold)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Text(if (estimate != null) "按解析档位显示  ·  $quality" else "当前音质  ·  $quality", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium)
            if (!selectable) Text("此曲目没有其他音质", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall)
            val other = choices.filterNot { it in history.played }
            var expanded by remember(s.current) { mutableStateOf(false) }
            if (other.isNotEmpty()) DropdownMenuItem(
                text = { Text(if (expanded) "收起未验证档位" else "查看未验证档位（${other.size}）") },
                onClick = { expanded = !expanded })
            choices.filter { expanded || it in history.played }.forEach { value ->
                val title = when (value) {
                    "128k" -> "128K · 标准"
                    "320k" -> "320K · 极高"
                    "flac" -> "FLAC · 无损"
                    else -> qualityLabels.getValue(value)
                }
                val selected = value == active
                DropdownMenuItem(text = {
                    Column {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        sizes[value]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }, leadingIcon = { TierIcon(value, MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
                    trailingIcon = { Text(tierBadge(value) + if (!selected) "" else if (estimate != null) "  ≈" else "  ✓") },
                    onClick = { s.selectQuality(value); menu = false })
            }
        }
    }
}

@Composable
private fun Player(s: MusicSession, song: Song, queue: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var extra by remember(song.url) { mutableStateOf("") }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Brush.linearGradient(
            listOf(colors.primaryContainer, colors.surface, colors.tertiaryContainer.copy(alpha = .6f))))
            .statusBarsPadding().navigationBarsPadding()) {
            val wide = maxWidth > maxHeight && maxWidth >= 540.dp
            val spacious = maxWidth >= 800.dp
            val gutter = if (spacious) 36.dp else 12.dp
            Column(Modifier.fillMaxSize().padding(horizontal = gutter)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Rounded.KeyboardArrowDown, "收起播放器") }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            SleepTimer(s)
                            if (remember(song) { song.hasMv }) IconButton({ extra = "MV" }) { Icon(Icons.Rounded.SmartDisplay, "MV") }
                            IconButton({ extra = "升降调" }) { Icon(Icons.Rounded.MusicNote, "升降调") }
                            IconButton({ extra = "播放速度" }) { Icon(Icons.Rounded.Speed, "播放速度") }
                            IconButton({ extra = "评论" }) { Icon(Icons.Rounded.ChatBubbleOutline, "评论") }
                            IconButton(queue) { Icon(Icons.Rounded.FormatListBulleted, "播放队列") }
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxWidth().weight(1f).padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(gutter)) {
                        Column(Modifier.fillMaxHeight().fillMaxWidth(if (spacious) .4f else .49f),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Cover(song, Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).padding(6.dp))
                            }
                            TrackInfo(s, song, false)
                            Transport(s)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) { key(song.url) { Lyrics(s, song, true) } }
                    }
                } else {
                    TrackInfo(s, song, true)
                    Column(Modifier.fillMaxWidth().weight(1f)) { key(song.url) { Lyrics(s, song, false) } }
                    Transport(s)
                }
            }
        }
    }
    if (extra.isNotEmpty()) key(song.url) { MusicExtras(s, song, extra) { extra = "" } }
}

@Composable
private fun TrackInfo(s: MusicSession, song: Song, compact: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (compact) Cover(song, Modifier.size(54.dp))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) { Labels(song) }
        DownloadButton(s, song)
        Heart(s, song)
    }
    if (s.activeDownload?.url == song.url) {
        if (s.downloadProgress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { s.downloadProgress / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Transport(s: MusicSession) {
    Column(Modifier.fillMaxWidth()) {
        SeekBar(s, compact = false)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(time(s.position), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
            QualityMenu(s)
            Text(durationText(s.duration), style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            PlaybackMode(s)
            IconButton({ s.skip(-1) }, enabled = s.queue.isNotEmpty()) { Icon(Icons.Rounded.SkipPrevious, "上一首") }
            PlayButton(s)
            IconButton({ s.skip(1) }, enabled = s.queue.isNotEmpty()) { Icon(Icons.Rounded.SkipNext, "下一首") }
            IconButton(s::stop, enabled = s.current != null) { Icon(Icons.Rounded.Stop, "停止") }
        }
    }
}

@Composable
internal fun Heart(s: MusicSession, item: Song) {
    IconButton({ s.favorite(item) }) {
        Icon(if (item.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (item.favorite) "取消收藏" else "收藏",
            tint = if (item.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MusicPage(s: MusicSession) {
    if (!s.canDownload) {
        MusicContent(s)
        return
    }
    var selection by remember { mutableStateOf<Song?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/*")) { uri ->
        val save = s.pendingSave
        s.pendingSave = null
        if (uri != null && save != null) s.download(save, uri)
        else if (uri != null) s.error = "下载任务已失效，请重新选择歌曲"
    }
    CompositionLocalProvider(LocalSaveAudio provides { item -> selection = item }) { MusicContent(s) }
    selection?.let { song ->
        DownloadQualityDialog(s, song, { selection = null }) { save ->
            s.pendingSave = save
            try {
                picker.launch(save.name)
                selection = null
            } catch (_: android.content.ActivityNotFoundException) {
                s.pendingSave = null
                throw MusicResponseError("系统没有可用的文件保存器")
            }
        }
    }
}

private val LocalSaveAudio = staticCompositionLocalOf<(Song) -> Unit> { error("下载不可用") }

@Composable
private fun DownloadQualityDialog(s: MusicSession, song: Song, close: () -> Unit, save: (AudioSave) -> Unit) {
    val scope = rememberCoroutineScope()
    val sizes = remember(song) { song.tierSizes() }
    val history = s.tiers(song)
    val catalog = remember(song) { song.availableTiers() }
    val supported = remember(song, history) {
        val candidates = history.options(catalog, download = true)
        if (catalog.isEmpty() && history.candidates == null && candidates.isEmpty()) listOf("").filter { song.allowsDownload(it) }
        else candidates.filter { song.allowsDownload(it) }
    }
    val verified = supported.filter { it in history.played || it.isEmpty() }
    val other = supported.filterNot { it in verified }
    var expanded by remember(song) { mutableStateOf(false) }
    val choices = if (expanded) verified + other else verified
    var resolving by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text("选择下载音质") },
        text = {
            Column {
                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text("仅保存你拥有或获准下载的音频", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f, fill = false).padding(top = 8.dp)) {
                    if (supported.isEmpty()) item { Text("当前来源没有可下载的档位") }
                    if (!expanded && verified.isEmpty() && other.isNotEmpty()) item {
                        Text("暂无已验证的播放音质", style = MaterialTheme.typography.bodySmall)
                    }
                    items(choices, key = { it }) { tier ->
                        if (tier == other.firstOrNull()) Text("未验证 · 以实际解析结果为准", style = MaterialTheme.typography.labelSmall)
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(when (tier) {
                                        "flac" -> "无损 · FLAC"
                                        "320k" -> "极高 · 320K"
                                        "128k" -> "标准 · 128K"
                                        else -> qualityLabels[tier] ?: "原始音质"
                                    })
                                    sizes[tier]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                }
                            },
                            leadingIcon = { TierIcon(tier, MaterialTheme.colorScheme.primary) },
                            trailingIcon = {
                                if (resolving == tier) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text(if (tier in history.played) "已播 · ${tierBadge(tier)}" else tierBadge(tier))
                            },
                            enabled = resolving == null,
                            onClick = {
                                resolving = tier
                                failure = null
                                scope.launch {
                                    try {
                                        val result = withTimeout(45000L) { s.prepareSave(song, tier) }
                                        ensureActive()
                                        save(result)
                                    } catch (_: TimeoutCancellationException) {
                                        failure = "解析超时，请重试"
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        failure = when (e) {
                                            is MusicResponseError -> e.reason
                                            is ScriptImportError -> e.message
                                            else -> "下载解析失败，" + networkReason(e)
                                        }
                                    } finally {
                                        resolving = null
                                    }
                                }
                            })
                    }
                    if (other.isNotEmpty()) item {
                        TextButton({ expanded = !expanded }, enabled = resolving == null) {
                            Text(if (expanded) "收起未验证档位" else "尝试未验证档位（${other.size}）")
                        }
                    }
                }
                if (resolving != null) Text("正在解析下载地址…")
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(close) { Text("取消") } })
}

@Composable
private fun MusicContent(s: MusicSession) {
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val colors = MaterialTheme.colorScheme
    var panel by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val platform = s.catalogPlatform
    val directory = remember(platform, s.selected, s.catalogRevision) { s.catalog() }
    var tab by remember { mutableIntStateOf(0) }
    var online by remember(s.selected, s.source?.script?.active) {
        mutableStateOf(directory.supported)
    }
    val browsing = tab == 1 && online
    var searchOpen by remember(tab, online, s.selected, platform) { mutableStateOf(false) }
    var query by remember(tab, online, s.selected, platform) { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    var lookup by remember(tab, online, s.selected, platform) { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var catalogError by remember(directory) { mutableStateOf<String?>(null) }
    var catalog by remember(directory, s.selected) { mutableStateOf(emptyList<Song>()) }
    var loaded by remember(directory, s.selected) { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(directory, s.selected, browsing, lookup, revision) {
        if (loaded == (lookup to revision)) return@LaunchedEffect
        if (!browsing) return@LaunchedEffect
        loading = true
        catalogError = null
        loaded = null
        catalog = emptyList()
        try {
            catalog = withContext(Dispatchers.IO) {
                if (lookup.isEmpty()) directory.recommended() else directory.search(lookup)
            }
            loaded = lookup to revision
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { catalogError = (e as? ScriptImportError)?.message ?: "在线曲库加载失败" }
        finally { loading = false }
    }
    val onlineScroll = remember(s.selected, platform) { LazyListState(0, 0) }
    val libraryScroll = remember(s.selected) { LazyListState(0, 0) }
    val favoritesScroll = rememberLazyListState()
    val historyScroll = rememberLazyListState()
    val searchScroll = remember(tab, query, lookup) { LazyListState(0, 0) }
    val scroll = when {
        searchOpen -> searchScroll
        browsing -> onlineScroll
        tab == 2 -> favoritesScroll
        tab == 3 -> historyScroll
        else -> libraryScroll
    }
    var downloadsOpen by remember { mutableStateOf(false) }
    if (s.canDownload && downloadsOpen) Downloads(s) { downloadsOpen = false }
    val closeSearch = {
        focusManager.clearFocus()
        query = ""
        lookup = ""
        searchOpen = false
    }
    androidx.activity.compose.BackHandler(searchOpen) { closeSearch() }
    var removal by remember { mutableStateOf<Song?>(null) }
    DisposableEffect(s) { s.onPage = true; onDispose { s.onPage = false } }
    val rows = remember(s.visible, s.library, s.queue, query, tab, browsing, catalog) {
        if (browsing) return@remember onlineRows(catalog, s.library)
        val songs = when (tab) {
            0 -> emptyList()
            2 -> s.library.filter { it.favorite }
            3 -> s.library.filter { it.played > 0 }.sortedByDescending { it.played }
            else -> s.visible
        }
        songs.filter { "${it.title} ${it.artist} ${it.album}".contains(query.trim(), true) }
    }
    val titles = listOf("推荐", "曲库", "收藏", "历史")
    var queueOpen by remember { mutableStateOf(false) }
    val choose: (Int) -> Unit = {
        if (it == 4) queueOpen = true else {
            closeSearch()
            tab = it
        }
    }
    if (queueOpen) QueuePanel(s) { queueOpen = false }
    val open = { panel = true }
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        BoxWithConstraints(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
            val rail = maxWidth >= 620.dp && maxHeight >= 260.dp
            val wide = rail && maxHeight >= 365.dp && maxWidth >= 730.dp
            Row {
                if (rail) {
                    MusicNavigation(s, tab, true, choose, open) { back?.onBackPressed() }
                    VerticalDivider(color = colors.outlineVariant.copy(.5f))
                }
                Column(Modifier.weight(1f)) {
                    val area = Modifier.weight(1f).fillMaxWidth()
                    if (tab == 0) {
                        MusicDiscovery(s, area, choose, open) { choose(1); online = false }
                    } else {
                        Column(area.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            key(tab, s.selected, platform) {
                                if (!searchOpen) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(titles[tab], Modifier.weight(1f), fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.headlineSmall)
                                        if (tab == 1 && s.canDownload) IconButton({ downloadsOpen = true }) {
                                            Icon(Icons.Rounded.Downloading, "下载管理")
                                        }
                                        IconButton({ searchOpen = true }) { Icon(Icons.Rounded.Search, "搜索" + titles[tab]) }
                                    }
                                } else {
                                    TextField(query, {
                                        query = it.take(100)
                                        if (browsing && it.isEmpty()) lookup = ""
                                    }, Modifier.fillMaxWidth().focusRequester(searchFocus), singleLine = true,
                                        placeholder = { Text(if (browsing) "在线搜索歌曲或歌手" else "搜索歌曲、歌手或专辑") },
                                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                            imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                                            if (browsing) { lookup = query.trim(); revision++ }
                                            focusManager.clearFocus()
                                        }),
                                        trailingIcon = {
                                            if (browsing) IconButton({
                                                lookup = query.trim()
                                                revision++
                                                focusManager.clearFocus()
                                            }) { Icon(Icons.Rounded.Search, "搜索") }
                                        },
                                        leadingIcon = {
                                            IconButton(closeSearch) { Icon(Icons.Rounded.ArrowBack, "关闭搜索") }
                                        }, shape = CircleShape,
                                        colors = TextFieldDefaults.colors(unfocusedContainerColor = colors.surface,
                                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                                    LaunchedEffect(Unit) { searchFocus.requestFocus() }
                                }
                                if (tab == 1) {
                                    Row(Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (directory.supported) FilterChip(online, { online = true; query = ""; lookup = "" }, { Text("在线曲库") }, shape = CircleShape)
                                        FilterChip(!online, { online = false; query = "" }, { Text("我的音乐") }, shape = CircleShape)
                                    }
                                }
                                if (browsing && loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LazyColumn(Modifier.weight(1f), state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (browsing && catalogError != null) item {
                                        TextButton({ revision++ }) { Text("$catalogError · 点击重试") }
                                    } else item {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            val title = when {
                                                !browsing -> "共"
                                                lookup.isBlank() -> "${if (s.source?.provider == true) s.sourceName else platformLabel(platform)}精选 ·"
                                                else -> "搜索结果 ·"
                                            }
                                            Text("$title ${rows.size} 首", Modifier.weight(1f), color = colors.onSurfaceVariant)
                                            TextButton({ s.start(rows.first(), rows) }, enabled = rows.isNotEmpty()) {
                                                Icon(Icons.Rounded.PlayArrow, null); Text("播放全部")
                                            }
                                        }
                                    }
                                    if (rows.isEmpty() && !(browsing && (loading || catalogError != null))) item {
                                        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(when (tab) {
                                                2 -> Icons.Rounded.FavoriteBorder
                                                3 -> Icons.Rounded.History
                                                else -> Icons.Rounded.Album
                                            }, null, Modifier.size(46.dp), tint = colors.primary)
                                            Text(when {
                                                browsing || query.isNotBlank() -> "没有匹配的歌曲"
                                                tab == 2 -> "点击歌曲旁的爱心加入收藏"
                                                tab == 3 -> "还没有播放记录"
                                                else -> "曲库里还没有歌曲"
                                            }, Modifier.padding(14.dp), color = colors.onSurfaceVariant)
                                            if (lookup.isNotBlank() || query.isNotBlank()) TextButton({ query = ""; lookup = ""; revision++ }) { Text("清空搜索") }
                                            else if (browsing) TextButton({ revision++ }) { Text("刷新曲库") }
                                            else if (tab == 1) Button(open) { Text("添加音乐") }
                                            else Button({ choose(1) }) { Text("浏览曲库") }
                                        }
                                    }
                                    items(rows, key = { it.url }) { item ->
                                        Surface(shape = RoundedCornerShape(18.dp),
                                            color = if (item.url == s.current) colors.primaryContainer else colors.surface) {
                                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Row(Modifier.weight(1f).clickable { s.start(item, rows) },
                                                    verticalAlignment = Alignment.CenterVertically) {
                                                    Cover(item, Modifier.size(48.dp))
                                                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) { TrackLabels(s, item) }
                                                    if (wide) Text(durationText(item.duration), style = MaterialTheme.typography.labelMedium)
                                                }
                                                Heart(s, item)
                                                DownloadButton(s, item)
                                                TrackMenu(s, item, if (browsing) null else ({ removal = item }))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    s.song?.let { song -> MusicBar(s, song) { choose(4) } }
                    if (!rail) MusicNavigation(s, tab, false, choose, open) { back?.onBackPressed() }
                }
            }
        }
    }
    if (panel) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { panel = false }) {
            Surface(shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("切换音乐源", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton({ panel = false }) { Icon(Icons.Rounded.Close, "关闭") }
                    }
                    Sources(s) { panel = false; if (tab > 1) choose(0) }
                }
            }
        }
    }
    removal?.let { item ->
        AlertDialog(onDismissRequest = { removal = null }, title = { Text("从曲库移除？") },
            text = { Text("从所有音乐源移除「${item.title}」的曲库记录，保留原文件。") },
            confirmButton = { TextButton({ s.remove(item); removal = null }) { Text("移除") } },
            dismissButton = { TextButton({ removal = null }) { Text("取消") } })
    }
    if (!panel) MusicError(s, open)
}

@Composable
private fun MusicNavigation(s: MusicSession, tab: Int, rail: Boolean, choose: (Int) -> Unit,
                            open: () -> Unit, home: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val entries: @Composable () -> Unit = {
        @Composable
        fun entry(icon: ImageVector, name: String, index: Int, click: () -> Unit) {
            val source = index == -1
            val tint = if (index == tab || source) colors.primary else colors.onSurfaceVariant
            Column(Modifier.width(if (rail) 76.dp else 58.dp).clip(RoundedCornerShape(14.dp))
                .clickable(onClick = click).padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(44.dp, 28.dp).background(when {
                    source -> colors.primary
                    index == tab -> colors.primaryContainer
                    else -> Color.Transparent
                }, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icon, if (source) "切换音乐源" else null, Modifier.size(21.dp),
                        tint = if (source) colors.onPrimary else tint)
                }
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tint,
                    style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            }
        }
        entry(Icons.Rounded.PlayCircle, "推荐", 0) { choose(0) }
        entry(Icons.Rounded.Album, "曲库", 1) { choose(1) }
        entry(Icons.Rounded.SwapHoriz, s.sourceName, -1, open)
        entry(Icons.Rounded.Favorite, "收藏", 2) { choose(2) }
        entry(Icons.Rounded.History, "历史", 3) { choose(3) }
        entry(Icons.Rounded.Home, "首页", -2, home)
    }
    if (rail) Column(Modifier.fillMaxHeight().width(84.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) { entries() }
    else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.SpaceEvenly) { entries() }
}

@Composable
private fun MusicError(s: MusicSession, chooseSource: (() -> Unit)? = null) {
    s.error?.let { message ->
        AlertDialog(onDismissRequest = { s.error = null }, title = { Text("音乐") }, text = { Text(message) },
            dismissButton = {
                if (chooseSource != null && (message.contains("音源") || message.contains("脚本"))) {
                    TextButton({ s.error = null; chooseSource() }) { Text("切换音源") }
                }
            },
            confirmButton = { TextButton({ s.error = null }) { Text("知道了") } })
    }
}

@Composable
private fun Sources(s: MusicSession, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<MusicSource?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun load(source: MusicSource?, block: () -> List<Song>) {
        scope.launch {
            busy = true
            try {
                val items = withContext(Dispatchers.IO) { block() }
                s.update(source, items)
                close()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                s.error = "未能导入，请检查地址、歌单格式或文件权限（${e.javaClass.simpleName}）"
            } finally { busy = false }
        }
    }
    fun online(source: MusicSource) = load(source) { importSource(source.address, source.name, source.playlist) }
    var notice by remember { mutableStateOf("") }
    fun subscribe(url: String, select: Boolean) {
        scope.launch {
            busy = true
            notice = "正在读取订阅…"
            try { notice = s.subscribe(url, select) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                notice = if (e is java.io.IOException) "订阅请求失败（${networkReason(e)}）"
                    else "订阅导入失败，请检查 HTTPS 地址和 plugins 列表（${e.javaClass.simpleName}）。"
            } finally { busy = false }
        }
    }
    fun script(link: String?, file: android.net.Uri? = null) {
        scope.launch {
            busy = true
            try {
                val direct = link?.let { scriptDownloadLink(it) }
                val text = withContext(Dispatchers.IO) {
                    if (file != null) readSourceText(requireNotNull(context.contentResolver.openInputStream(file)))
                    else downloadSource(requireNotNull(direct))
                }
                val item = s.inspectMusicScript(checkScriptText(text), direct)
                when {
                    s.sources.any { it.address == item.address && it.script == null } ->
                        s.error = "此地址已用作歌单或音频，请先移除原来源。"
                    !sourceNameAvailable(s.sources, item.address, item.name) ->
                        s.error = "已存在同名音乐源，请先移除同名来源或通过原地址更新。"
                    else -> s.registerScript(item, text)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                s.error = when (e) {
                    is SourceHttpError -> "脚本下载失败（HTTP ${e.status}），请检查链接。"
                    is javax.net.ssl.SSLException -> "脚本下载失败，无法建立安全连接。"
                    is java.io.IOException -> if (file == null) "脚本下载失败，请检查网络或改用本地文件。" else "脚本文件读取失败。"
                    is ScriptImportError -> e.message
                    else -> "无法导入 JS，请检查文件权限和脚本格式。"
                }
            } finally { busy = false }
        }
    }
    val jsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) script(null, file)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) load(null) { files.distinct().map { localSong(context, it) } }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        @Composable
        fun option(id: String, label: String, source: MusicSource? = null) {
            val chosen = s.selected == id
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(if (chosen) colors.primaryContainer else colors.surfaceContainer)
                .clickable(enabled = !busy) { s.select(id); close() }.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(if (chosen) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                    tint = if (chosen) colors.primary else colors.onSurfaceVariant)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(if (source?.provider == true) "音乐插件 · ${source.script?.version}" else source?.script?.let { "JS v${it.version} · ${it.platforms.size} 个平台" }
                        ?: "${s.library.fromSource(id).size} 首", style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
                if (source != null) {
                    if (!source.script?.subscription.isNullOrEmpty()) IconButton({ subscribe(requireNotNull(source.script).subscription, false) }, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, "刷新所属订阅")
                    } else if (source.script != null && id.startsWith("https:", true)) IconButton({ script(id) }, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, "更新${source.name}")
                    }
                    if (source.playlist) IconButton({ online(source) }, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, "刷新${source.name}")
                    }
                    IconButton({ removing = source }, enabled = !busy) {
                        Icon(Icons.Rounded.DeleteOutline, "移除${source.name}")
                    }
                }
            }
            if (source?.provider == true) {
                var pick by remember(id) { mutableStateOf(false) }
                Box {
                    TextButton({ pick = true }, enabled = !busy) {
                        Text("解析 · " + (s.binding(source)?.name ?: "自动匹配") + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(pick, { pick = false }) {
                        DropdownMenuItem(text = { Text("自动匹配") }, onClick = { s.bind(source, null); pick = false })
                        s.sources.filter { !it.provider && it.script != null }.forEach { lx ->
                            DropdownMenuItem(text = { Text(lx.name) }, onClick = { s.bind(source, lx); pick = false })
                        }
                    }
                }
            }
            source?.script?.takeUnless { source.provider }?.let { info ->
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    info.platforms.forEach { platform ->
                        FilterChip(chosen && info.active == platform,
                            { s.selectPlatform(source, platform); close() },
                            { Text(platformLabel(platform)) }, enabled = !busy)
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall)
        option("", "全部音乐")
        option(LOCAL, "本地音乐")
        val groups = listOf("音乐插件" to s.sources.filter { it.provider },
            "解析插件" to s.sources.filter { !it.provider && it.script != null },
            "歌单与直链" to s.sources.filter { it.script == null })
        for ((label, entries) in groups) {
            if (entries.isEmpty()) continue
            Text("$label  ·  ${entries.size}", style = MaterialTheme.typography.titleSmall, color = colors.primary)
            entries.forEach { option(it.address, it.name, it) }
        }
        Button({ adding = true }, Modifier.fillMaxWidth(), enabled = !busy) {
            Icon(Icons.Rounded.Add, null); Text(" 添加音乐源")
        }
        OutlinedButton({
            try { picker.launch(arrayOf("audio/*")) }
            catch (e: android.content.ActivityNotFoundException) { s.error = "设备没有可用的文件选择器" }
        }, Modifier.fillMaxWidth(), enabled = !busy) {
            Icon(Icons.Rounded.FolderOpen, null); Text(" 导入本地音乐")
        }
    }
    if (adding) SourceDialog(s.sources, { adding = false }, { adding = false; subscribe(it, true) }, { link ->
        adding = false
        if (link != null) script(link)
        else try { jsPicker.launch(arrayOf("*/*")) }
        catch (e: android.content.ActivityNotFoundException) { s.error = "设备没有可用的文件选择器" }
    }) { source -> adding = false; online(source) }
    removing?.let { source ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("移除「${source.name}」？") },
            text = { Text("仅属于这个源的歌曲和播放记录将从曲库中移除，其他源和本地文件不受影响。") },
            confirmButton = { TextButton({ s.update(source, emptyList()); removing = null }) { Text("移除") } },
            dismissButton = { TextButton({ removing = null }) { Text("取消") } })
    }
    MusicError(s)
}

@Composable
private fun SourceDialog(sources: List<MusicSource>, close: () -> Unit, subscribe: (String) -> Unit, script: (String?) -> Unit, add: (MusicSource) -> Unit) {
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var manualKind by remember { mutableIntStateOf(0) }
    val address = remember(url) {
        runCatching { onlineAddress(java.net.URI(""), scriptDownloadLink(url)) }.getOrNull()
    }
    val detected = isScriptLink(address)
    val kind = if (detected) 2 else if (subscriptionLink(url)) 3 else manualKind
    val validName = sourceNameAvailable(sources, url.trim(), title.trim())
    AlertDialog(onDismissRequest = close, title = { Text("添加音乐源") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "歌单", 3 to "订阅", 2 to "JS 脚本", 1 to "音频直链").forEach { (i, label) ->
                    FilterChip(kind == i, { manualKind = i }, label = { Text(label) }, enabled = !detected || i == 2)
                }
            }
            if (kind == 2) {
                OutlinedButton({ script(null) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.FolderOpen, null); Text(" 选择本地 .js 文件")
                }
            } else if (kind != 3) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("音乐源名称") },
                    placeholder = { Text("例如：我的歌单") }, singleLine = true, isError = title.isNotBlank() && !validName)
                if (title.isNotBlank() && !validName) Text("此名称已使用，请换一个名称", color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text(if (kind == 2) "或粘贴 HTTPS 脚本地址" else "HTTPS 地址") }, singleLine = true,
                isError = url.isNotBlank() && address == null)
            Text(when (kind) {
                3 -> "MusicFree / 星海插件订阅。仅添加可信订阅，部分插件会明文请求公开目录。一次最多 24 个。"
                0 -> "填写 M3U 或 JSON 歌单地址。JSON 支持 tracks 数组，每项需有 url。"
                1 -> "填写可直接播放的音频地址，源名称也将作为歌曲名。"
                else -> (when {
                    detected && address.toString() != url.trim() -> "已识别 OpenList 分享链接，将自动下载 JS 文件。"
                    detected -> "已识别 JS 链接。"
                    else -> ""
                }) +
                    "仅导入可信脚本。脚本保存在本机，播放时会联网，部分初始化请求使用明文 HTTP。"
            }, style = MaterialTheme.typography.bodySmall)
            Text("请勿填写带密码或令牌的地址。", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { Button({
        if (kind == 3) subscribe(url.trim()) else if (kind == 2) script(url.trim()) else add(MusicSource(url.trim(), title.trim(), kind == 0))
    }, enabled = address != null && (kind >= 2 || validName)) { Text("添加") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
