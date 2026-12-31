package com.github.tvbox.osc.mobile.ext.music

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import kotlinx.coroutines.*

internal data class LyricLine(val ms: Int, val text: String)
private val stamp = Regex("""\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
private val lineTime = Regex("""^\[(\d{1,9}),\d{1,9}]""")
private val wordTime = Regex("""\(\d{1,9},\d{1,9}(?:,\d{1,9})?\)""")
private val offset = Regex("""(?i)\[offset:([+-]?\d+)]""")

private fun encodedLyric(text: String): Boolean {
    if (text.length < 64) return false
    var digits = 0
    for (c in text) {
        if (c.isWhitespace()) continue
        if (c !in '0'..'9' && c !in 'a'..'f' && c !in 'A'..'F') return false
        digits++
    }
    return digits >= 64
}

internal fun lyricLines(raw: String): List<LyricLine> {
    if (encodedLyric(raw.removePrefix("\uFEFF"))) return emptyList()
    val shift = offset.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(-600000, 600000) ?: 0
    val lines = raw.take(120000).lineSequence().map { it.trim().removePrefix("\uFEFF") }.filter { it.isNotEmpty() && !encodedLyric(it.replace(stamp, "")) }.take(4000).toList()
    val timed = lines.flatMap { line ->
        val start = lineTime.find(line)
        if (start != null) {
            val text = line.substring(start.value.length).replace(wordTime, "").trim().take(500)
            if (text.isBlank() || encodedLyric(text)) return@flatMap emptyList()
            return@flatMap listOf(LyricLine((start.groupValues[1].toInt() + shift).coerceAtLeast(0), text))
        }
        val words = line.replace(stamp, "").trim().take(500)
        if (words.isBlank()) emptyList() else stamp.findAll(line).take(30).map {
            val (min, sec, frac) = it.destructured
            val millis = when (frac.length) {
                1 -> frac.toInt() * 100
                2 -> frac.toInt() * 10
                3 -> frac.toInt()
                else -> 0
            }
            LyricLine((min.toInt()*60000 + sec.toInt()*1000 + millis + shift).coerceAtLeast(0), words)
        }.toList()
    }
    return if (timed.isNotEmpty()) timed.sortedBy { it.ms }
        else lines.filterNot { it.startsWith("[") && it.endsWith("]") }.map { LyricLine(-1,it.take(500)) }
}

internal fun activeLine(lines: List<LyricLine>, ms: Int): Int {
    if (lines.firstOrNull()?.ms == -1) return -1
    var low = 0
    var high = lines.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (lines[middle].ms <= ms) low = middle + 1 else high = middle
    }
    return low - 1
}

@Composable
internal fun Lyrics(s: MusicSession, song: Song, wide: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val file = remember(song.url) { java.io.File(context.filesDir, "lyrics-${providerKey(song.url)}.lrc") }
    var lines by remember(song.url) { mutableStateOf(emptyList<LyricLine>()) }
    var status by remember(song.url) { mutableStateOf("正在加载歌词…") }
    var revision by remember(song.url) { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val text = readSourceText(requireNotNull(context.contentResolver.openInputStream(uri)))
                    require(text.length <= 120000 && lyricLines(text).isNotEmpty())
                    file.writeText(text)
                }
                revision++
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { s.error = "无法读取歌词，请选择 UTF-8 格式的 LRC 或文本文件。" }
        }
    }
    LaunchedEffect(song.url, song.identifiers, revision) {
        status = "正在加载歌词…"
        try {
            val saved = withContext(Dispatchers.IO) { if (file.isFile) file.readText() else null }
            val local = withContext(Dispatchers.Default) { saved?.let(::lyricLines) }
            if (!local.isNullOrEmpty()) lines = local
            else if (song.platform == null) status = "暂无歌词"
            else {
                val raw = s.lyrics(song)
                lines = withContext(Dispatchers.Default) { lyricLines(raw) }
                status = if (raw.isBlank()) "音源未返回歌词" else "歌词格式无法识别"
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "歌词加载失败" }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (lines.isEmpty()) status else "歌词", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        if (lines.isEmpty() && song.platform != null && status != "正在加载歌词…") {
            TextButton({ revision++ }) { Text("重试") }
        }
        if (lines.isNotEmpty()) {
            IconButton({ s.resizeLyrics(-2) }, enabled = s.lyricSize > -4) { Icon(Icons.Rounded.Remove, "缩小歌词") }
            IconButton({ s.resizeLyrics(2) }, enabled = s.lyricSize < 8) { Icon(Icons.Rounded.Add, "放大歌词") }
        }
        TextButton({
            try { picker.launch(arrayOf("*/*")) }
            catch (_: android.content.ActivityNotFoundException) { s.error = "设备没有文件选择器" }
        }) { Text("导入 LRC") }
    }
    if (lines.isEmpty()) return
    val list = rememberLazyListState()
    val font = (if (wide) 24 else 16) + s.lyricSize
    val active = activeLine(lines, s.position)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val middle = (maxHeight / 2 - (16 + font / 2).dp).coerceAtLeast(0.dp)
        LaunchedEffect(active, lines, middle) {
            if (active >= 0) list.animateScrollToItem(active)
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = middle)) {
            itemsIndexed(lines) { index, line ->
                val highlighted = active == index
                Text(line.text, Modifier.fillMaxWidth().clickable(enabled = s.ready && line.ms >= 0) { s.seek(line.ms) }
                    .padding(vertical = 12.dp), textAlign = if (wide) TextAlign.Start else TextAlign.Center,
                    style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                    fontSize = font.sp, lineHeight = (font + 8).sp,
                    fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Normal,
                    color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(.58f))
            }
        }
    }
}
