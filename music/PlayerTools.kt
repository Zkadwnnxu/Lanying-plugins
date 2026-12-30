package com.github.tvbox.osc.mobile.ext.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun TrackMenu(s: MusicSession, song: Song, remove: (() -> Unit)? = null) {
    var open by remember(song.url) { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "更多歌曲操作") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(if (s.current == null) "立即播放" else "下一首播放") },
                enabled = s.current != song.url, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null) },
                onClick = { open = false; s.enqueueNext(song) })
            if (remove != null) DropdownMenuItem(text = { Text("移出曲库") },
                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, onClick = { open = false; remove() })
        }
    }
}

@Composable
internal fun Downloads(s: MusicSession, close: () -> Unit) {
    if (!s.canDownload) return
    PlayerPanel(close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("下载管理", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(close) { Icon(Icons.Rounded.Close, "关闭下载管理") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("选择音质后解析地址，文件保存在你选择的位置。", style = MaterialTheme.typography.bodySmall) }
            s.activeDownload?.let { song ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(song.title, Modifier.weight(1f))
                        if (s.downloadProgress >= 0) Text("${s.downloadProgress}%")
                        TextButton(s::cancelDownload) { Text("取消") }
                    }
                    if (s.downloadProgress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator({ s.downloadProgress / 100f }, Modifier.fillMaxWidth())
                }
            }
            s.failedDownload?.let { song ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("未完成 · " + song.title, Modifier.weight(1f))
                        DownloadButton(s, song)
                    }
                }
            }
            item { Text("已保存 · ${s.downloads.size}", style = MaterialTheme.typography.titleMedium) }
            items(s.downloads) { record ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(record.substringAfter('|'), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton({ s.forgetDownload(record) }) { Icon(Icons.Rounded.Close, "移除记录，保留文件") }
                }
            }
            if (s.downloads.isEmpty()) item { Text("暂无下载记录") }
        }
    }
}

@Composable
internal fun SleepTimer(s: MusicSession) {
    var open by remember { mutableStateOf(false) }
    val active = s.sleepUntil > 0
    Box {
        IconButton({ open = true }) {
            Icon(Icons.Rounded.Timer, "定时关闭", tint = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current)
        }
        DropdownMenu(open, { open = false }) {
            var left by remember { mutableLongStateOf(0) }
            LaunchedEffect(s.sleepUntil) {
                while (s.sleepUntil > 0) {
                    left = (s.sleepUntil - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
                    delay(1000)
                }
            }
            Text(if (active) "剩余 ${left / 60000} 分 ${left / 1000 % 60} 秒" else "定时关闭音乐",
                Modifier.padding(16.dp), style = MaterialTheme.typography.labelLarge)
            listOf(1, 5, 15, 30, 60, 90).forEach { minutes ->
                DropdownMenuItem(text = { Text("$minutes 分钟") }, onClick = { s.sleepAfter(minutes); open = false })
            }
            if (active) DropdownMenuItem(text = { Text("取消定时") }, onClick = { s.sleepAfter(0); open = false })
        }
    }
}

@Composable
internal fun PlaybackMode(s: MusicSession, modifier: Modifier = Modifier) {
    val icon = when (s.mode) {
        1 -> Icons.Rounded.RepeatOne
        2 -> Icons.Rounded.Shuffle
        3 -> Icons.AutoMirrored.Rounded.ArrowForward
        else -> Icons.Rounded.Repeat
    }
    IconButton(s::cycle, modifier) {
        Icon(icon, playbackModes[s.mode], Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

// Material sliders otherwise consume up/down as value changes and trap the TV remote.
@Composable
internal fun Modifier.sliderNavigation(): Modifier {
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) focus.moveFocus(direction)
        true
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun SeekBar(s: MusicSession, compact: Boolean) {
    var drag by remember(s.current) { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    val duration = s.duration.coerceAtLeast(1)
    val value = drag ?: s.position.toFloat()
    val colors = MaterialTheme.colorScheme
    val height = if (compact) 22.dp else 36.dp
    Slider(value, { drag = it }, Modifier.fillMaxWidth().height(height).sliderNavigation()
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { event ->
            val delta = when (event.key) {
                Key.DirectionLeft -> -5000
                Key.DirectionRight -> 5000
                else -> return@onPreviewKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) s.seek(s.position + delta)
            true
        }, enabled = s.ready && s.duration > 0, valueRange = 0f..duration.toFloat(),
        onValueChangeFinished = { drag?.let { s.seek(it.toInt()) }; drag = null },
        thumb = {
            Box(Modifier.size(if (focused || drag != null) 14.dp else if (compact) 6.dp else 10.dp)
                .background(colors.primary, CircleShape))
        },
        track = {
            Canvas(Modifier.fillMaxWidth().height(if (focused) 5.dp else if (compact) 2.dp else 3.dp)) {
                drawLine(colors.onSurface.copy(.16f), Offset(0f, center.y), Offset(size.width, center.y), size.height, StrokeCap.Round)
                drawLine(colors.primary, Offset(0f, center.y), Offset(size.width * (value / duration).coerceIn(0f, 1f), center.y),
                    size.height, StrokeCap.Round)
            }
        })
}

@Composable
internal fun DragHandle(s: MusicSession, song: Song, state: LazyListState) {
    val scope = rememberCoroutineScope()
    Icon(Icons.Rounded.DragHandle, "拖动调整顺序", Modifier.width(32.dp).height(48.dp)
        .pointerInput(song.url, state) {
            var distance = 0f
            detectDragGestures(onDragStart = { distance = 0f }) { change, delta ->
                change.consume()
                distance += delta.y
                val info = state.layoutInfo
                val row = info.visibleItemsInfo.find { it.key == song.url } ?: return@detectDragGestures
                if (row.size == 0) return@detectDragGestures
                val step = (distance / row.size).toInt()
                if (step == 0) return@detectDragGestures
                val index = s.queue.indexOf(song.url)
                if (index < 0) return@detectDragGestures
                val target = (index + step).coerceIn(s.queue.indices)
                if (target != index) {
                    s.moveQueued(song.url, target - index)
                    distance -= (target - index) * row.size
                    if (target <= info.visibleItemsInfo.first().index || target >= info.visibleItemsInfo.last().index)
                        scope.launch { state.scrollBy((target - index) * row.size.toFloat()) }
                }
            }
        })
}
