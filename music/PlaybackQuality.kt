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
        val header = ByteArray(26)
        context.contentResolver.openInputStream(uri)?.use { input ->
            var read = 0
            while (read < header.size) {
                val count = input.read(header, read, header.size - read)
                if (count <= 0) break
                read += count
            }
            if (read == header.size) flacHeaderQuality(header)?.let { return it }
        }
        extractor.setDataSource(context, uri, null)
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (!mime.startsWith("audio/")) continue
            val rate = if (format.containsKey(MediaFormat.KEY_BIT_RATE)) format.getInteger(MediaFormat.KEY_BIT_RATE) else null
            val bits = if (format.containsKey("bits-per-sample")) format.getInteger("bits-per-sample") else null
            return qualityText(mime, rate, "", bits).takeUnless { it == "未知" }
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
    val mime = format?.getString(MediaFormat.KEY_MIME)?.takeUnless { it == "audio/raw" } ?: runCatching {
        mp.metrics?.getString(MediaPlayer.MetricsConstants.MIME_TYPE_AUDIO)
    }.getOrNull()
    val bitrate = runCatching { format?.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrNull()
    val bits = runCatching { format?.getInteger("bits-per-sample") }.getOrNull()
    return qualityText(mime, bitrate, requested, bits)
}

internal fun reportedQuality(preferred: String, actual: String): String? {
    val reported = if (actual == "hires") "flac24bit" else actual
    if (reported !in qualityLabels) return null
    if (preferred.isNotEmpty() && preferred != reported) throw ScriptImportError("音源未提供所选音质。")
    return reported
}

internal fun resumePosition(position: Int, duration: Int): Int =
    if (duration > 0) position.coerceIn(0, duration - 1) else position.coerceAtLeast(0)

internal fun flacHeaderQuality(bytes: ByteArray): String? {
    if (bytes.size < 26 || String(bytes, 0, 4, Charsets.US_ASCII) != "fLaC" || (bytes[4].toInt() and 127) != 0) return null
    // STREAMINFO packs the sample depth minus one across two bytes.
    val depth = (((bytes[20].toInt() and 1) shl 4) or ((bytes[21].toInt() and 255) ushr 4)) + 1
    return if (depth >= 24) "Hi-Res" else "无损"
}

internal fun qualityText(mime: String?, bitrate: Int?, requested: String, bits: Int? = null): String {
    val audio = mime?.lowercase()
    if (audio in setOf("audio/flac", "audio/x-flac", "audio/alac", "audio/x-alac")) {
        return when {
            bits == null || bits <= 0 -> "无损（位深未知）"
            bits >= 24 -> "Hi-Res"
            else -> "无损"
        }
    }
    if (audio == "audio/eac3-joc") return "Atmos"
    if (audio != "audio/raw" && bitrate != null && bitrate >= 1000) {
        return when (bitrate / 1000) {
            128 -> "标准"
            320 -> "极高"
            else -> "${bitrate / 1000} kbps"
        }
    }
    return qualityLabels[requested]?.let { "请求 $it" } ?: "未知"
}

internal data class TrackTiers(
    val played: Set<String> = emptySet(),
    val candidates: List<String>? = null,
    val unavailable: Set<String> = emptySet(),
    val downloadFailures: Set<String> = emptySet()
) {
    fun options(catalog: List<String>, download: Boolean): List<String> {
        val supported = candidates?.let { choices -> choices.filter { catalog.isEmpty() || it in catalog } } ?: catalog
        return qualityLabels.keys.filter { key ->
            (key in played || key in supported) && key !in unavailable && (!download || key !in downloadFailures)
        }
    }

    fun observed(requested: String, actual: String): TrackTiers {
        val rejected = if (requested in qualityLabels && requested != actual) unavailable + requested else unavailable
        return copy(played = (played - rejected) + actual, unavailable = rejected - actual)
    }
}
