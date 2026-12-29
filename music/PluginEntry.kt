package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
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
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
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
                        shadowElevation = 6.dp, modifier = Modifier.widthIn(max = 280.dp)) {
                        Row(Modifier.height(52.dp).padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(song, Modifier.size(32.dp))
                            Text(song.title, Modifier.weight(1f).padding(horizontal = 6.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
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

private fun time(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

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
private fun MusicBar(s: MusicSession, song: Song, queue: () -> Unit) {
    var panel by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(s.playing) { while (s.playing) { s.tick(); delay(500) } }
    Surface(tonalElevation = 3.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            Column {
                LinearProgressIndicator(
                    progress = { (s.position.toFloat() / s.duration.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp))
                Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable(onClickLabel = "展开播放器") { panel = "歌词" },
                        verticalAlignment = Alignment.CenterVertically) {
                        Cover(song, Modifier.size(40.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) { Labels(song) }
                    }
                    if (wide) {
                        Text(time(s.position) + " / " + time(s.duration), style = MaterialTheme.typography.labelSmall)
                        IconButton(s::cycle) {
                            Icon(listOf(Icons.Rounded.Repeat, Icons.Rounded.RepeatOne, Icons.Rounded.Shuffle)[s.mode],
                                listOf("列表循环", "单曲循环", "随机播放")[s.mode])
                        }
                    }
                    IconButton({ s.skip(-1) }) { Icon(Icons.Rounded.SkipPrevious, "上一首") }
                    PlayButton(s)
                    IconButton({ s.skip(1) }) { Icon(Icons.Rounded.SkipNext, "下一首") }
                    if (wide) {
                        IconButton({ panel = "歌词" }) { Text("词") }
                        QualityMenu(s)
                        IconButton({ panel = "MV" }) { Text("MV") }
                        TextButton({ panel = "倍速与升降调" }) { Text("${s.speed}×") }
                        IconButton({ panel = "评论" }) { Icon(Icons.Rounded.ChatBubbleOutline, "评论") }
                        IconButton(queue) { Icon(Icons.Rounded.FormatListBulleted, "播放队列") }
                    } else Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "更多播放选项") }
                        DropdownMenu(menu, { menu = false }) {
                            listOf("歌词与音质", "MV", "评论", "倍速与升降调", "播放队列", "切换播放模式").forEach { title ->
                                DropdownMenuItem(text = { Text(title) }, onClick = {
                                    menu = false
                                    when (title) {
                                        "播放队列" -> queue()
                                        "切换播放模式" -> s.cycle()
                                        "歌词与音质" -> panel = "歌词"
                                        else -> panel = title
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
    }
    if (panel == "歌词") androidx.compose.ui.window.Dialog(onDismissRequest = { panel = "" },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Player(s, song, { panel = ""; queue() }) { panel = "" }
    } else if (panel.isNotEmpty()) key(song.url) { MusicExtras(s, song, panel) { panel = "" } }
}

@Composable
private fun MusicExtras(s: MusicSession, song: Song, panel: String, close: () -> Unit) {
    var cursor by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var problem by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val video = panel == "MV"
    val tuning = panel == "倍速与升降调"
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
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 4.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(panel, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(close) { Icon(Icons.Rounded.Close, "关闭") }
                }
                val data = result
                when {
                    tuning -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("播放速度  ${s.speed}×")
                        Slider(s.speed, { s.adjust(Math.round(it * 20) / 20f, s.semitones) },
                            valueRange = 0.5f..2f, steps = 29)
                        Text("升降调  ${s.semitones} 半音")
                        Slider(s.semitones.toFloat(), { s.adjust(s.speed, Math.round(it)) },
                            valueRange = -12f..12f, steps = 23)
                        TextButton({ s.adjust(1f, 0) }) { Text("恢复原速原调") }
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
        }
    }
}

@Composable
private fun QualityMenu(s: MusicSession) {
    val selectable = s.options.isNotEmpty()
    var menu by remember(s.current) { mutableStateOf(false) }
    Box {
        TextButton(onClick = { menu = true }, enabled = selectable && !s.switchingQuality && s.ready,
            modifier = Modifier.widthIn(max = 104.dp),
            contentPadding = PaddingValues(horizontal = 4.dp),
            colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.primary)) {
            Text(if (s.switchingQuality) "切换中…" else s.currentQuality + if (selectable) " ▾" else "", maxLines = 1,
                style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Text("选择音质", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium)
            s.options.asReversed().forEach { value ->
                val title = when (value) {
                    "128k" -> "128K · 标准"
                    "320k" -> "320K · 极高"
                    "flac" -> "FLAC · 无损"
                    else -> qualityLabels.getValue(value)
                }
                DropdownMenuItem(text = { Text(title) },
                    trailingIcon = { if (value == s.preferred) Text("✓") },
                    onClick = { s.selectQuality(value); menu = false })
            }
        }
    }
}

@Composable
private fun Player(s: MusicSession, song: Song, queue: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var extra by remember { mutableStateOf("") }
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
                    Spacer(Modifier.weight(1f))
                    IconButton({ extra = "MV" }) { Text("MV") }
                    TextButton({ extra = "倍速与升降调" }) { Text("${s.speed}×") }
                    IconButton({ extra = "评论" }) { Icon(Icons.Rounded.ChatBubbleOutline, "评论") }
                    IconButton(queue) { Icon(Icons.Rounded.FormatListBulleted, "播放队列") }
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
        val filename = downloadName(song, android.os.Process.is64Bit())
        var pending by remember { mutableStateOf<Song?>(null) }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/*")) { uri ->
            val selected = pending
            pending = null
            if (uri != null && selected != null) s.download(selected, uri)
        }
        if (filename != null) IconButton(enabled = !s.downloading, onClick = {
            pending = song
            try {
                save.launch(filename)
            } catch (_: android.content.ActivityNotFoundException) {
                pending = null
                s.error = "系统没有可用的文件保存器"
            }
        }) { Icon(Icons.Rounded.Download, "下载音乐") }
        Heart(s, song)
    }
    if (s.downloading) {
        if (s.downloadProgress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { s.downloadProgress / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Transport(s: MusicSession) {
    var drag by remember(s.current) { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth()) {
        Slider(drag ?: s.position.toFloat(), { drag = it }, valueRange = 0f..s.duration.coerceAtLeast(1).toFloat(),
            enabled = s.ready && s.duration > 0, onValueChangeFinished = { drag?.let { s.seek(it.toInt()) }; drag = null })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(time(drag?.toInt() ?: s.position), style = MaterialTheme.typography.labelMedium)
            QualityMenu(s)
            Text(time(s.duration), style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(s::cycle) {
                Icon(listOf(Icons.Rounded.Repeat, Icons.Rounded.RepeatOne, Icons.Rounded.Shuffle)[s.mode],
                    listOf("列表循环", "单曲循环", "随机播放")[s.mode])
            }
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
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val colors = MaterialTheme.colorScheme
    var panel by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val platform = s.catalogPlatform
    val directory = remember(platform, s.selected, s.catalogRevision) { s.catalog() }
    var query by remember(directory.supported) { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }
    var online by remember(s.selected, s.source?.script?.active) {
        mutableStateOf(directory.supported)
    }
    val browsing = tab == 1 && online
    var lookup by remember(tab, online) { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    var catalog by remember(directory, s.selected) { mutableStateOf(emptyList<Song>()) }
    LaunchedEffect(directory, s.selected, browsing, lookup, revision) {
        if (!browsing) return@LaunchedEffect
        loading = true
        unavailable = false
        catalog = emptyList()
        try {
            catalog = withContext(Dispatchers.IO) {
                if (lookup.isEmpty()) directory.recommended() else directory.search(lookup)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { unavailable = true }
        finally { loading = false }
    }
    var removal by remember { mutableStateOf<Song?>(null) }
    DisposableEffect(s) { s.onPage = true; onDispose { s.onPage = false } }
    val rows = remember(s.visible, s.library, s.queue, query, tab, browsing, catalog) {
        if (browsing) return@remember onlineRows(catalog, s.library)
        val songs = when (tab) {
            0 -> emptyList()
            2 -> s.library.filter { it.favorite }
            3 -> s.library.filter { it.played > 0 }.sortedByDescending { it.played }
            4 -> s.queueSongs
            else -> s.visible
        }
        songs.filter { "${it.title} ${it.artist} ${it.album}".contains(query.trim(), true) }
    }
    val titles = listOf("推荐", "曲库", "收藏", "历史", "播放队列")
    val choose: (Int) -> Unit = { tab = it; query = "" }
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
                        Row(area.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            key(tab, s.selected, platform) {
                                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(titles[tab], Modifier.weight(1f), fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.headlineSmall)
                                            TextButton({ choose(4) }) { Icon(Icons.Rounded.FormatListBulleted, null); Text(" 队列") }
                                        }
                                    }
                                    if (tab == 1) item {
                                        Row(Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (directory.supported) FilterChip(online, { online = true; query = "" }, { Text("在线曲库") }, shape = CircleShape)
                                            FilterChip(!online, { online = false; query = "" }, { Text("我的音乐") }, shape = CircleShape)
                                            TextButton(open) { Text("添加音乐") }
                                        }
                                    }
                                    item {
                                        TextField(query, {
                                            query = it.take(100)
                                            if (browsing && it.isEmpty()) lookup = ""
                                        }, Modifier.fillMaxWidth(), singleLine = true,
                                            placeholder = { Text(if (browsing) "在线搜索歌曲或歌手" else "搜索歌曲、歌手或专辑") },
                                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                                imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                                                if (browsing) { lookup = query.trim(); revision++ }
                                                focusManager.clearFocus()
                                            }),
                                            trailingIcon = { if (browsing) TextButton({ lookup = query.trim(); revision++ }) { Text("搜索") } },
                                            leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = CircleShape,
                                            colors = TextFieldDefaults.colors(unfocusedContainerColor = colors.surface,
                                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                                    }
                                    if (browsing && loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                                    else if (browsing && unavailable) item {
                                        TextButton({ revision++ }) { Text("在线曲库加载失败，点击重试") }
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
                                    if (rows.isEmpty() && !(browsing && (loading || unavailable))) item {
                                        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(when (tab) {
                                                2 -> Icons.Rounded.FavoriteBorder
                                                3 -> Icons.Rounded.History
                                                4 -> Icons.Rounded.FormatListBulleted
                                                else -> Icons.Rounded.Album
                                            }, null, Modifier.size(46.dp), tint = colors.primary)
                                            Text(when {
                                                browsing || query.isNotBlank() -> "没有匹配的歌曲"
                                                tab == 2 -> "点击歌曲旁的爱心加入收藏"
                                                tab == 3 -> "还没有播放记录"
                                                tab == 4 -> "播放歌曲后会在这里显示队列"
                                                else -> "曲库里还没有歌曲"
                                            }, Modifier.padding(14.dp), color = colors.onSurfaceVariant)
                                            if (browsing || query.isNotBlank()) TextButton({ query = ""; lookup = ""; revision++ }) { Text("清空搜索") }
                                            else if (tab == 1) Button(open) { Text("添加音乐") }
                                            else Button({ choose(1) }) { Text("浏览曲库") }
                                        }
                                    }
                                    items(rows, key = { it.url }) { item ->
                                        Surface(onClick = { s.start(item, rows) }, shape = RoundedCornerShape(18.dp),
                                            color = if (item.url == s.current) colors.primaryContainer else colors.surface) {
                                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Cover(item, Modifier.size(48.dp))
                                                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) { Labels(item) }
                                                if (wide && item.duration > 0) Text(time(item.duration), style = MaterialTheme.typography.labelMedium)
                                                Heart(s, item)
                                                if (!browsing) IconButton({ removal = item }) { Icon(Icons.Rounded.MoreVert, "移出曲库") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    s.song?.let { MusicBar(s, it) { choose(4) } }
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
