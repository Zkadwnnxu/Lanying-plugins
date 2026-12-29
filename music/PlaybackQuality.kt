package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.media.MediaPlayer

internal fun localQuality(context: Context, uri: Uri): String? {
    if (uri.scheme != "file" && uri.scheme != "content") return null
    val extractor = MediaExtractor()
    try {
        // Some Android extractors expose decoded PCM even for a FLAC input.
        val flac = context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
            input.read() == 0x66 && input.read() == 0x4c && input.read() == 0x61 && input.read() == 0x43
        }
        if (flac == true) return "无损"
        extractor.setDataSource(context, uri, null)
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (!mime.startsWith("audio/")) continue
            val rate = if (format.containsKey(MediaFormat.KEY_BIT_RATE)) format.getInteger(MediaFormat.KEY_BIT_RATE) else null
            return qualityText(mime, rate, "").takeUnless { it == "未知" }
        }
    } catch (_: java.io.IOException) {
        return null
    } catch (_: RuntimeException) {
        return null
    } finally {
        extractor.release()
    }
    return null
}

internal fun playbackQuality(mp: MediaPlayer, requested: String): String {
    val format = runCatching {
        mp.trackInfo.firstOrNull { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }?.format
    }.getOrNull()
    val mime = format?.getString(MediaFormat.KEY_MIME) ?: runCatching {
        mp.metrics?.getString(MediaPlayer.MetricsConstants.MIME_TYPE_AUDIO)
    }.getOrNull()
    val bitrate = runCatching { format?.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrNull()
    return qualityText(mime, bitrate, requested)
}

internal fun qualityText(mime: String?, bitrate: Int?, requested: String): String {
    val codec = when (mime?.lowercase()) {
        "audio/flac", "audio/x-flac", "audio/alac", "audio/x-alac" -> return "无损"
        "audio/mpeg" -> "MP3"
        "audio/aac", "audio/mp4a-latm" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/raw" -> "PCM"
        else -> null
    }
    if (bitrate != null && bitrate >= 1000) return "${bitrate / 1000} kbps"
    return codec ?: qualityLabels[requested]?.let { "请求 $it" } ?: "未知"
}
