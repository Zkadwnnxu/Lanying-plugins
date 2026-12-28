package com.github.tvbox.osc.mobile.ext.music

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun MusicDiscovery(
    s: MusicSession, modifier: Modifier, choose: (Int) -> Unit, open: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tracks = remember(s.visible) { recommendedTracks(s.visible) }
    val latest = remember(s.library) { s.library.filter { it.played > 0 }.maxByOrNull { it.played } }
    val collections = s.sources.filter { it.script == null }
    BoxWithConstraints(modifier) {
        val large = maxWidth >= 690.dp
        val gap = if (large) 18.dp else 12.dp
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(gap),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("推荐", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    IconButton({ choose(1) }) { Icon(Icons.Rounded.Search, "搜索曲库") }
                    IconButton({ choose(4) }) { Icon(Icons.Rounded.QueueMusic, "播放队列") }
                }
            }
            item {
                val hero: @Composable (Modifier) -> Unit = { frame ->
                    Box(frame.clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(
                        listOf(colors.primary, colors.primary.copy(alpha = .82f), colors.tertiary)))) {
                        Canvas(Modifier.matchParentSize()) {
                            val center = Offset(size.width * .86f, size.height * .56f)
                            val r = minOf(size.width * .37f, size.height * .66f)
                            drawCircle(colors.onPrimary.copy(.13f), r, center)
                            repeat(28) { i ->
                                drawCircle(colors.onPrimary.copy(.24f), r * (.35f + i * .024f), center, style = Stroke(1.dp.toPx()))
                            }
                            drawCircle(colors.primaryContainer, r * .32f, center)
                            drawCircle(colors.primary, r * .064f, center)
                        }
                        Column(Modifier.fillMaxHeight().fillMaxWidth(.68f).padding(20.dp),
                            verticalArrangement = Arrangement.SpaceBetween) {
                            Text("为你推荐", color = colors.onPrimary, style = MaterialTheme.typography.labelLarge)
                            Column {
                                Text(tracks.firstOrNull()?.title ?: "从曲库开始", color = colors.onPrimary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.headlineSmall)
                                Text(tracks.firstOrNull()?.artist ?: "导入歌曲，生成专属推荐", color = colors.onPrimary.copy(.88f),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            }
                            Button({ if (tracks.isEmpty()) open() else s.start(tracks.first(), tracks) },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.onPrimary, contentColor = colors.primary),
                                contentPadding = PaddingValues(horizontal = 14.dp)) {
                                Icon(if (tracks.isEmpty()) Icons.Rounded.Add else Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                                Text(if (tracks.isEmpty()) " 添加歌曲" else " 立即播放")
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
                if (large) Row(Modifier.fillMaxWidth().height(212.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    hero(Modifier.weight(1.8f).fillMaxHeight())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                        favorites(Modifier.weight(1f))
                        history(Modifier.weight(1f))
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    hero(Modifier.fillMaxWidth().height(206.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        favorites(Modifier.weight(1f).heightIn(min = 82.dp))
                        history(Modifier.weight(1f).heightIn(min = 82.dp))
                    }
                }
            }
            if (s.song != null) item { Player(s, false, Modifier.fillMaxWidth()) }
            if (tracks.isNotEmpty()) {
                item { Text("曲库精选", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(tracks.take(12), key = { it.url }) { song ->
                            Column(Modifier.width(126.dp).clip(RoundedCornerShape(14.dp)).clickable { s.start(song, tracks) }) {
                                Cover(song, Modifier.size(126.dp))
                                Spacer(Modifier.height(6.dp))
                                Labels(song)
                            }
                        }
                    }
                }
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
                        Shortcut("本地音乐", "${s.library.fromSource(LOCAL).size} 首", Icons.Rounded.LibraryMusic,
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
