package com.github.tvbox.osc.mobile.ext.music

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.mobile.extension.ExtensionRegistry
import com.github.tvbox.osc.mobile.extension.MobileExtension
import com.github.tvbox.osc.mobile.extension.NavTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class PluginEntry : MobileExtension {
    override fun register(registry: ExtensionRegistry) {
        registry.navTab(NavTab("music.main", "音乐", Icons.Outlined.MusicNote, Icons.Rounded.MusicNote, 45) {
            MusicPage(it)
        })
    }
}

private fun time(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
private fun MusicPage(bottom: Dp) {
    val context = LocalContext.current
    var queue by remember { mutableStateOf(emptyList<Uri>()) }
    var names by remember { mutableStateOf(emptyList<String>()) }
    var index by remember { mutableIntStateOf(0) }
    var generation by remember { mutableIntStateOf(0) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun select(i: Int) {
        index = i
        generation++
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) {
            names = emptyList()
            queue = it.distinct()
            select(0)
        }
    }
    LaunchedEffect(queue) {
        val tracks = queue
        names = withContext(Dispatchers.IO) {
            tracks.map { uri ->
                runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull() ?: uri.lastPathSegment.orEmpty()
            }
        }
    }
    DisposableEffect(generation) {
        error = null
        position = 0
        duration = 0
        drag = null
        val mp = queue.getOrNull(index)?.let { uri ->
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setOnPreparedListener {
                    duration = it.duration.coerceAtLeast(0)
                    player = it
                    it.start()
                    playing = true
                }
                setOnCompletionListener {
                    playing = false
                    position = duration
                    if (index < queue.lastIndex) select(index + 1)
                }
                setOnErrorListener { _, what, extra ->
                    player = null
                    playing = false
                    error = "无法播放此音频 ($what / $extra)"
                    true
                }
                try {
                    setDataSource(context, uri)
                    prepareAsync()
                } catch (e: Exception) {
                    error = "无法打开音频 · ${e.localizedMessage}"
                }
            }
        }
        onDispose {
            mp?.release()
            player = null
            playing = false
        }
    }
    LaunchedEffect(playing, player) {
        while (playing) {
            position = player?.currentPosition ?: 0
            delay(400)
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 18.dp).padding(bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("音乐", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            Button(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("选择音频") }
        }
        Surface(shape = RoundedCornerShape(24.dp), color = colors.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(error ?: names.getOrNull(index) ?: if (queue.isEmpty()) "选择本地歌曲开始播放" else "读取中…",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Slider(value = drag ?: position.coerceIn(0, duration).toFloat(), onValueChange = { drag = it },
                    valueRange = 0f..duration.coerceAtLeast(1).toFloat(), enabled = player != null && duration > 0,
                    onValueChangeFinished = {
                        drag?.let { position = it.toInt(); player?.seekTo(position) }
                        drag = null
                    })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(time(drag?.toInt() ?: position), Modifier.weight(1f))
                    IconButton({ select(index - 1) }, enabled = index > 0) { Icon(Icons.Rounded.SkipPrevious, "上一首") }
                    FilledIconButton({
                        player?.let { if (playing) it.pause() else it.start(); playing = !playing }
                    }, enabled = player != null) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "暂停" else "播放")
                    }
                    IconButton({ select(index + 1) }, enabled = index < queue.lastIndex) { Icon(Icons.Rounded.SkipNext, "下一首") }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { Text(time(duration)) }
                }
            }
        }
        Text("播放队列 · ${queue.size}", style = MaterialTheme.typography.titleSmall)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(names) { i, name ->
                Surface(onClick = { select(i) }, shape = RoundedCornerShape(16.dp),
                    color = if (i == index) colors.secondaryContainer else colors.surface) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (i == index) Icon(Icons.Rounded.MusicNote, "当前歌曲") else Text((i + 1).toString())
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
