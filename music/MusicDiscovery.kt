package com.github.tvbox.osc.mobile.ext.music

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun MusicDiscovery(
    s: MusicSession, modifier: Modifier, choose: (Int) -> Unit, open: () -> Unit, showLibrary: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val platform = s.catalogPlatform
    val catalog = remember(platform, s.selected, s.catalogRevision) { s.catalog() }
    val label = if (platform.isEmpty() || s.source?.provider == true) s.sourceName else platformLabel(platform)
    var section by remember(catalog.supported) { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searchLists by remember { mutableStateOf(false) }
    var detail by remember(catalog, s.selected) { mutableStateOf<OnlineList?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLazyListState()
    val target = detail
    val listing = target == null && (section == 1 || section == 2 || (section == 3 && searchLists))
    val local = remember(s.visible) { recommendedTracks(s.visible) }
    var remoteTracks by remember(catalog, s.selected) { mutableStateOf(emptyList<Song>()) }
    var lists by remember(catalog, s.selected) { mutableStateOf(emptyList<OnlineList>()) }
    var busy by remember(catalog, s.selected) { mutableStateOf(false) }
    var failed by remember(catalog, s.selected) { mutableStateOf<String?>(null) }
    val change: (Int) -> Unit = { section = it; detail = null }
    var origin by remember(catalog, s.selected) { mutableStateOf<Pair<Int, OnlineList?>?>(null) }
    var originOffset by remember { mutableIntStateOf(0) }
    val closeSearch: () -> Unit = {
        focusManager.clearFocus()
        section = origin?.first ?: 0
        detail = origin?.second
    }
    BackHandler(target != null || section != 0) {
        when {
            target != null -> detail = null
            section == 3 -> closeSearch()
            else -> change(0)
        }
    }
    LaunchedEffect(catalog, s.selected, section, target, query, searchLists, refresh) {
        remoteTracks = emptyList()
        lists = emptyList()
        failed = null
        busy = false
        // The search action lives in the first list item, so only its pixel offset can vary.
        val restoring = section != 3 && origin != null
        state.scrollToItem(0, if (restoring) originOffset else 0)
        if (restoring) origin = null
        if (!catalog.supported) return@LaunchedEffect
        if (section == 3 && query.isBlank()) return@LaunchedEffect
        busy = true
        try {
            if (listing) lists = withContext(Dispatchers.IO) {
                when (section) {
                    1 -> catalog.charts()
                    2 -> catalog.playlists()
                    else -> catalog.searchLists(query)
                }
            } else {
                val online = withContext(Dispatchers.IO) {
                    when {
                        target != null -> catalog.songs(target)
                        section == 3 -> catalog.search(query)
                        else -> catalog.recommended()
                    }
                }
                remoteTracks = if (section != 0) online else {
                    val liked = s.library.filter { it.favorite }.map { it.artist }.toSet()
                    online.sortedByDescending { it.artist in liked }.take(30)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed = (e as? ScriptImportError)?.message ?: "目录加载失败" }
        finally { busy = false }
    }
    val tracks = when {
        catalog.supported -> remoteTracks
        platform.isEmpty() -> local
        else -> emptyList()
    }
    val featured = tracks
    val names = listOf("推荐", if (platform == "mg") "榜单歌单" else "排行榜", "歌单", "搜索")
    val latest = remember(s.library) { s.library.filter { it.played > 0 }.maxByOrNull { it.played } }
    val collections = s.sources.filter { it.script == null }
    BoxWithConstraints(modifier) {
        val large = maxWidth >= 690.dp
        val gap = if (large) 18.dp else 12.dp
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(gap),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (target != null) IconButton({ detail = null }) { Icon(Icons.Rounded.ArrowBack, "返回列表") }
                    Text(target?.name ?: names[section], Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    if (section == 3) IconButton(closeSearch) {
                        Icon(Icons.Rounded.Close, "关闭搜索")
                    } else IconButton({
                        if (catalog.supported) {
                            origin = section to target
                            originOffset = state.firstVisibleItemScrollOffset
                            change(3)
                        } else showLibrary()
                    }) { Icon(Icons.Rounded.Search, "搜索歌曲") }
                }
            }
            if (section != 3) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    names.take(if (catalog.supported) 3 else 1).forEachIndexed { index, name ->
                        FilterChip(section == index, { change(index) }, { Text(name) }, shape = CircleShape)
                    }
                }
            }
            if (section == 3 && target == null) item {
                Column {
                    OutlinedTextField(text, { text = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("歌名、歌手或歌单") }, shape = RoundedCornerShape(18.dp),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                            query = text.trim(); refresh++; focusManager.clearFocus()
                        }),
                        trailingIcon = { IconButton({
                            query = text.trim()
                            refresh++
                            focusManager.clearFocus()
                        }) { Icon(Icons.Rounded.Search, "搜索") } })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!searchLists, { searchLists = false }, { Text("歌曲") })
                        FilterChip(searchLists, { searchLists = true }, { Text("歌单") })
                    }
                }
            }
            if (section == 0) item {
                val hero: @Composable (Modifier) -> Unit = { frame ->
                    Box(frame.clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(
                        listOf(colors.primary, colors.primary.copy(alpha = .82f), colors.tertiary)))) {
                        featured.firstOrNull()?.let { track ->
                            Cover(track, Modifier.align(Alignment.CenterEnd).padding(end = 14.dp)
                                .fillMaxHeight(.82f).aspectRatio(1f))
                        }
                        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                            listOf(colors.primary, colors.primary.copy(.9f), Color.Transparent))))
                        Column(Modifier.fillMaxHeight().fillMaxWidth(.66f).padding(10.dp),
                            verticalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text(featured.firstOrNull()?.title ?: "发现音乐", color = colors.onPrimary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleLarge)
                                Text(featured.firstOrNull()?.artist ?: "在线精选与本地音乐", color = colors.onPrimary.copy(.88f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            }
                            Button({ if (featured.isEmpty()) open() else s.start(featured.first(), featured) },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.onPrimary, contentColor = colors.primary),
                                contentPadding = PaddingValues(horizontal = 14.dp)) {
                                Icon(if (featured.isEmpty()) Icons.Rounded.Add else Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                                Text(if (featured.isEmpty()) " 添加歌曲" else " 立即播放")
                            }
                        }
                    }
                }
                val favorites: @Composable (Modifier) -> Unit = {
                    Shortcut("我的收藏", "${s.library.count { it.favorite }} 首", Icons.Rounded.Favorite, it) { choose(2) }
                }
                val history: @Composable (Modifier) -> Unit = {
                    Shortcut("最近播放", latest?.title ?: "暂无播放记录", Icons.Rounded.History, it) { choose(3) }
                }
                if (large) Row(Modifier.fillMaxWidth().height(158.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    hero(Modifier.weight(1.8f).fillMaxHeight())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                        favorites(Modifier.weight(1f))
                        history(Modifier.weight(1f))
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    hero(Modifier.fillMaxWidth().height(154.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        favorites(Modifier.weight(1f).heightIn(min = 82.dp))
                        history(Modifier.weight(1f).heightIn(min = 82.dp))
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (section == 0 && catalog.supported) "$label · 热门精选" else label,
                        Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    if (tracks.isNotEmpty()) TextButton({ s.start(tracks.first(), tracks) }) { Text("播放全部") }
                    if (catalog.supported && (section != 3 || query.isNotBlank())) IconButton({ refresh++ }) { Icon(Icons.Rounded.Refresh, "刷新在线内容") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (!catalog.supported && platform.isNotEmpty()) Text("$label 暂未提供在线目录")
                else if (failed != null) TextButton({ refresh++ }) { Text("$failed · 点击重试") }
                else if (lists.isEmpty() && tracks.isEmpty())
                    Text(if (section == 3 && query.isBlank()) "输入关键词搜索$label" else "暂无结果")
            }
            items(lists, key = { it.id }) { list ->
                Surface(onClick = { detail = list }, shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(Song("", list.name, "", cover = list.cover), Modifier.size(62.dp))
                        Text(list.name, Modifier.weight(1f).padding(horizontal = 14.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (list.count > 0) Text("${list.count} 首", style = MaterialTheme.typography.bodySmall)
                        Icon(Icons.Rounded.ChevronRight, null)
                    }
                }
            }
            if (section != 0) itemsIndexed(tracks, key = { _, song -> song.url }) { index, song ->
                val row = s.library.find { it.url == song.url } ?: song
                Surface(shape = RoundedCornerShape(16.dp),
                    color = if (row.url == s.current) colors.primaryContainer else colors.surface) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clickable { s.start(row, tracks) },
                            verticalAlignment = Alignment.CenterVertically) {
                            if (large) Text((index + 1).toString(), Modifier.width(34.dp), color = colors.primary)
                            Cover(row, Modifier.size(if (large) 52.dp else 40.dp))
                            Column(Modifier.weight(1f).padding(horizontal = if (large) 12.dp else 6.dp)) { TrackLabels(s, row) }
                        }
                        Heart(s, row)
                        DownloadButton(s, row)
                        TrackMenu(s, row)
                    }
                }
            }
            if (section == 0) {
                if (tracks.isNotEmpty()) {

                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(tracks, key = { it.url }) { song ->
                                Column(Modifier.width(126.dp).clip(RoundedCornerShape(14.dp))
                                    .clickable { s.start(song, tracks) }) {
                                    Cover(song, Modifier.size(126.dp))
                                    Spacer(Modifier.height(6.dp))
                                    Labels(song)
                                }
                            }
                        }
                    }
                }
                if (local.isNotEmpty()) item {
                    Shortcut("我的曲库", "${local.size} 首 · 本地与收藏", Icons.Rounded.Album, Modifier.fillMaxWidth()) { showLibrary() }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("我的歌单", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        TextButton({ choose(1) }) { Text("查看曲库"); Icon(Icons.Rounded.ChevronRight, null) }
                    }
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        item {
                            Shortcut("本地音乐", "${s.library.fromSource(LOCAL).size} 首", Icons.Rounded.Album,
                                Modifier.width(192.dp).height(84.dp)) { s.select(LOCAL); choose(1) }
                        }
                        items(collections, key = { it.address }) { source ->
                            Shortcut(source.name, "${s.library.fromSource(source.address).size} 首", Icons.Rounded.MusicNote,
                                Modifier.width(192.dp).height(84.dp)) { s.select(source.address); choose(1) }
                        }
                        item {
                            Shortcut("添加歌单", "本地或在线", Icons.Rounded.Add, Modifier.width(192.dp).height(84.dp), open)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shortcut(title: String, caption: String, icon: ImageVector, modifier: Modifier, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, modifier = modifier, color = colors.surface, shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(40.dp).background(colors.primaryContainer, CircleShape).padding(9.dp), tint = colors.primary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(caption, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
