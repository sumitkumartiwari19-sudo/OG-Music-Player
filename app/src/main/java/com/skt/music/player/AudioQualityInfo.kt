package com.skt.music.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.util.Locale

/**
 * Formats Media3 audio [Format] metadata into a crisp audiophile chip string
 * like "SQ | AAC | 44.1 kHz | 132 kbps" or "HI-RES | FLAC | 96 kHz | 2840 kbps".
 */
object AudioQualityFormatter {

    fun formatLabel(format: Format?, filePath: String? = null): String {
        val codec = resolveCodecLabel(format, filePath)
        val sampleRate = format?.sampleRate?.takeIf { it > 0 }
        val bitrateKbps = format?.let {
            val raw = when {
                it.averageBitrate > 0 -> it.averageBitrate
                it.bitrate > 0 -> it.bitrate
                else -> -1
            }
            if (raw > 0) raw / 1000 else null
        }

        val tier = when {
            isLossless(codec) && (sampleRate ?: 0) >= 48_000 -> "HI-RES"
            isLossless(codec) -> "LOSSLESS"
            (bitrateKbps ?: 0) >= 256 -> "HQ"
            else -> "SQ"
        }

        val parts = mutableListOf(tier, codec)
        sampleRate?.let { hz ->
            val kHz = hz / 1000.0
            val formatted = if (hz % 1000 == 0) {
                "${hz / 1000} kHz"
            } else {
                String.format(Locale.US, "%.1f kHz", kHz)
            }
            parts.add(formatted)
        }
        bitrateKbps?.let { kbps ->
            parts.add("$kbps kbps")
        }
        return parts.joinToString(" | ")
    }

    private fun resolveCodecLabel(format: Format?, filePath: String?): String {
        val mime = format?.sampleMimeType ?: format?.containerMimeType
        val fromMime = when (mime) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_OPUS -> "OPUS"
            MimeTypes.AUDIO_VORBIS -> "OGG"
            MimeTypes.AUDIO_RAW -> "PCM"
            MimeTypes.AUDIO_WAV -> "WAV"
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "EAC3"
            MimeTypes.AUDIO_AC3 -> "AC3"
            MimeTypes.AUDIO_AMR_NB, MimeTypes.AUDIO_AMR_WB -> "AMR"
            else -> null
        }
        if (fromMime != null) return fromMime

        val codecHint = format?.codecs?.lowercase(Locale.US).orEmpty()
        if ("mp4a" in codecHint || "aac" in codecHint) return "AAC"
        if ("flac" in codecHint) return "FLAC"
        if ("opus" in codecHint) return "OPUS"
        if ("vorbis" in codecHint) return "OGG"

        val ext = filePath?.substringAfterLast('.', "")?.uppercase(Locale.US).orEmpty()
        return if (ext.isNotBlank() && ext.length <= 5) ext else "AUDIO"
    }

    private fun isLossless(codec: String): Boolean =
        codec == "FLAC" || codec == "ALAC" || codec == "WAV" || codec == "PCM" || codec == "APE" || codec == "WV"
}
