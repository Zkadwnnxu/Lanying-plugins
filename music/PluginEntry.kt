package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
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

    override fun register(registry: ExtensionRegistry) {
        registry.navTab(NavTab("music.main", "音乐", Icons.Outlined.MusicNote, Icons.Rounded.MusicNote, 45) {
            MusicPage(music(LocalContext.current), it)
        })
        registry.rootOverlay(RootOverlay { ctx ->
            val s = music(LocalContext.current)
            val song = s.song
            if (!ctx.hidden && !s.onPage && song != null) {
                Box(Modifier.fillMaxSize().padding(bottom = ctx.navInset + 10.dp, start = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.BottomCenter) {
                    Surface(onClick = { ctx.openTab("music.main") }, shape = RoundedCornerShape(24.dp),
                        shadowElevation = 6.dp, modifier = Modifier.widthIn(max = 440.dp)) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(song, Modifier.size(44.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) { Labels(song) }
                            PlayButton(s)
                            IconButton({ s.skip(1) }) { Icon(Icons.Rounded.SkipNext, "下一首") }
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
private fun Cover(song: Song?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(16))) {
        val palettes = listOf(listOf(0xff132257, 0xff5151ea, 0xff5de7e5),
            listOf(0xff482453, 0xffe65c81, 0xffffc586), listOf(0xff073843, 0xff008699, 0xffa2efbb))
        val colors = palettes[Math.floorMod(song?.title?.hashCode() ?: 0, palettes.size)].map { Color(it) }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(colors))
            val w = size.minDimension
            val c = Offset(w * .67f, w * .42f)
            drawCircle(Color(0xff0c143d).copy(.62f), w * .48f, c)
            repeat(23) { drawCircle(Color.White.copy(.14f), w * (.18f + .013f * it), c, style = Stroke(w * .002f)) }
            drawCircle(Brush.linearGradient(colors.reversed()), w * .16f, c)
            drawCircle(Color.White, w * .025f, c)
            repeat(5) { i ->
                val y = w * (.67f + i * .04f)
                val path = Path().apply {
                    moveTo(0f, y)
                    cubicTo(w * .35f, y - w * .38f, w * .47f, y + w * .55f, w, y - w * .06f)
                }
                drawPath(path, Color.White.copy(.8f), style = Stroke(w * .008f))
            }
        }
        song?.cover?.takeIf { it.isNotBlank() }?.let {
            AsyncImage(if (it.startsWith("/")) File(it) else it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun Labels(song: Song) {
    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
    Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = LocalContentColor.current.copy(.68f))
}

@Composable
private fun PlayButton(s: MusicSession) {
    FilledIconButton({
        if (s.current == null) s.library.firstOrNull()?.let { s.start(it, s.library) } else s.toggle()
    }, enabled = s.ready || (s.current == null && s.library.isNotEmpty()), modifier = Modifier.size(48.dp)) {
        if (s.current != null && !s.ready) CircularProgressIndicator(Modifier.size(20.dp))
        else Icon(if (s.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.playing) "暂停" else "播放")
    }
}

@Composable
private fun Player(s: MusicSession, wide: Boolean, modifier: Modifier) {
    val song = s.song ?: s.library.firstOrNull()
    val colors = MaterialTheme.colorScheme
    var drag by remember(s.current) { mutableStateOf<Float?>(null) }
    LaunchedEffect(s.playing) { while (s.playing) { s.tick(); delay(500) } }
    Column(modifier.clip(RoundedCornerShape(26.dp)).background(Brush.verticalGradient(
        listOf(colors.primaryContainer, colors.surface))).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (wide) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Cover(song, Modifier.aspectRatio(1f).fillMaxSize())
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!wide) Cover(song, Modifier.size(62.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                if (song != null) Labels(song) else {
                    Text("还没有歌曲", fontWeight = FontWeight.Bold)
                    Text("导入本地音频或添加在线歌单", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (song != null) Heart(s, song)
        }
        Slider(drag ?: s.position.toFloat(), { drag = it }, valueRange = 0f..s.duration.coerceAtLeast(1).toFloat(),
            enabled = s.ready && s.duration > 0, onValueChangeFinished = { drag?.let { s.seek(it.toInt()) }; drag = null })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(time(drag?.toInt() ?: s.position), style = MaterialTheme.typography.labelMedium)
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
private fun Heart(s: MusicSession, item: Song) {
    IconButton({ s.favorite(item) }) {
        Icon(if (item.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (item.favorite) "取消收藏" else "收藏",
            tint = if (item.favorite) Color(0xffed476b) else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MusicPage(s: MusicSession, bottom: Dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var online by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    var removal by remember { mutableStateOf<Song?>(null) }
    DisposableEffect(s) { s.onPage = true; onDispose { s.onPage = false } }
    fun load(block: () -> List<Song>) {
        scope.launch {
            importing = true
            try {
                val items = withContext(Dispatchers.IO) { block() }
                s.add(items)
                filter = 0
                query = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { s.error = "导入失败，请检查地址、格式或文件权限（${e.javaClass.simpleName}）" }
            finally { importing = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) load { files.distinct().map { localSong(context, it) } }
    }
    val rows = remember(s.library, s.queue, query, filter) {
        val songs = when (filter) {
            1 -> s.library.filter { it.favorite }
            2 -> s.library.filter { it.played > 0 }.sortedByDescending { it.played }
            3 -> s.library.filter { it.url.startsWith("https:", true) }
            4 -> s.library.associateBy { it.url }.let { map -> s.queue.mapNotNull(map::get) }
            else -> s.library
        }
        songs.filter { "${it.title} ${it.artist} ${it.album}".contains(query.trim(), true) }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp).padding(bottom = bottom + 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("音乐", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            TextButton({ online = true }, enabled = !importing) { Icon(Icons.Rounded.Link, null); Text(" 在线源") }
            Button({
                try { picker.launch(arrayOf("audio/*")) }
                catch (e: android.content.ActivityNotFoundException) { s.error = "设备没有可用的文件选择器" }
            }, enabled = !importing) { Text("导入本地") }
        }
        if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 680.dp && maxHeight >= 320.dp
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (wide) Player(s, true, Modifier.fillMaxHeight().fillMaxWidth(.39f))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!wide) item { Player(s, false, Modifier.fillMaxWidth()) }
                    item {
                        TextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                            placeholder = { Text("搜索歌曲、歌手或专辑") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                            shape = CircleShape, colors = TextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                    }
                    item {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("全部", "收藏", "最近播放", "在线", "队列").forEachIndexed { i, label ->
                                FilterChip(filter == i, { filter = i }, { Text(label) }, shape = CircleShape)
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("共 ${rows.size} 首", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton({ s.start(rows.first(), rows) }, enabled = rows.isNotEmpty()) {
                                Icon(Icons.Rounded.PlayArrow, null); Text("播放全部")
                            }
                        }
                    }
                    if (rows.isEmpty()) item {
                        Text(if (s.library.isEmpty()) "从设备导入歌曲，或粘贴 HTTPS 音频和歌单链接。" else "这里还没有匹配的歌曲",
                            Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(rows, key = { it.url }) { item ->
                        Surface(onClick = { s.start(item, rows) }, shape = RoundedCornerShape(18.dp),
                            color = if (item.url == s.current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(item, Modifier.size(48.dp))
                                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) { Labels(item) }
                                if (wide && item.duration > 0) Text(time(item.duration), style = MaterialTheme.typography.labelMedium)
                                Heart(s, item)
                                IconButton({ removal = item }) { Icon(Icons.Rounded.MoreVert, "移出曲库") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (online) SourceDialog({ online = false }) { url, title, list ->
        online = false
        load { importSource(url, title, list) }
    }
    removal?.let { item ->
        AlertDialog(onDismissRequest = { removal = null }, title = { Text("从曲库移除？") },
            text = { Text("仅移除「${item.title}」的记录，保留原文件。") },
            confirmButton = { TextButton({ s.remove(item); removal = null }) { Text("移除") } },
            dismissButton = { TextButton({ removal = null }) { Text("取消") } })
    }
    s.error?.let { message ->
        AlertDialog(onDismissRequest = { s.error = null }, title = { Text("音乐") }, text = { Text(message) },
            confirmButton = { TextButton({ s.error = null }) { Text("知道了") } })
    }
}

@Composable
private fun SourceDialog(close: () -> Unit, add: (String, String, Boolean) -> Unit) {
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(true) }
    AlertDialog(onDismissRequest = close, title = { Text("添加在线音乐") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(list, { list = true }, { Text("M3U / JSON 歌单") })
                FilterChip(!list, { list = false }, { Text("音频直链") })
            }
            OutlinedTextField(url, { url = it }, label = { Text("HTTPS 地址") }, singleLine = true)
            if (!list) OutlinedTextField(title, { title = it }, label = { Text("歌曲名称（可选）") }, singleLine = true)
            Text(if (list) "一次导入歌单中的歌曲。JSON 支持 tracks 数组，每项需有 url，可填 title、artist、album 和 cover。"
                else "仅添加你有权访问的音频链接，请勿填写含有密码或令牌的地址。", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { Button({ add(url.trim(), title, list) }, enabled = url.trim().startsWith("https://", true)) { Text("导入") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
