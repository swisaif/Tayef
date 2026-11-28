package fr.swisaif.tayef.domain.player

/** Disposition des canaux audio annoncée par le décodeur (ticket #91). */
sealed interface ChannelLayout {
    data object Mono : ChannelLayout
    data object Stereo : ChannelLayout

    /** 5.1, 7.1… : écrit tel quel, sans traduction. */
    data class Surround(val label: String) : ChannelLayout

    /** Autre nombre de canaux : affiché en nombre. */
    data class Count(val channels: Int) : ChannelLayout
}

/**
 * Libellés du panneau « Infos du flux » (ticket #91), tirés **seulement** de ce que Media3 annonce pour le flux en cours :
 * une valeur absente ou non renseignée (`Format.NO_VALUE`, négative ou nulle) n'est jamais affichée ni devinée.
 */
object StreamLabels {

    /** Nom courant du codec vidéo d'après son type MIME, ou le type tel quel s'il n'est pas connu ici. */
    fun videoCodec(mime: String?): String? = when (val m = mime?.lowercase()?.takeIf { it.isNotBlank() }) {
        null -> null
        "video/avc" -> "H.264"
        "video/hevc" -> "H.265 (HEVC)"
        "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/mpeg2" -> "MPEG-2"
        "video/mp4v-es" -> "MPEG-4"
        "video/dolby-vision" -> "Dolby Vision"
        else -> m
    }

    /** Nom courant du codec audio d'après son type MIME, ou le type tel quel s'il n'est pas connu ici. */
    fun audioCodec(mime: String?): String? = when (val m = mime?.lowercase()?.takeIf { it.isNotBlank() }) {
        null -> null
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        "audio/eac3-joc" -> "E-AC-3 JOC"
        "audio/ac4" -> "AC-4"
        "audio/true-hd" -> "TrueHD"
        "audio/vnd.dts" -> "DTS"
        "audio/vnd.dts.hd" -> "DTS-HD"
        "audio/mpeg" -> "MP3"
        "audio/mpeg-l2" -> "MP2"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "PCM"
        else -> m
    }

    fun channels(count: Int?): ChannelLayout? = when {
        count == null || count <= 0 -> null
        count == 1 -> ChannelLayout.Mono
        count == 2 -> ChannelLayout.Stereo
        count == 6 -> ChannelLayout.Surround("5.1")
        count == 8 -> ChannelLayout.Surround("7.1")
        else -> ChannelLayout.Count(count)
    }

    /** Valeur entière renseignée (strictement positive), sinon `null` (`Format.NO_VALUE` vaut -1). */
    fun known(value: Int?): Int? = value?.takeIf { it > 0 }

    /** Images par seconde renseignées, sinon `null`. */
    fun known(value: Float?): Float? = value?.takeIf { it > 0f && it.isFinite() }

    /** Débit en bits par seconde de [bytes] transférés en [ms], ou `null` sans durée mesurable. */
    fun bitsPerSecond(bytes: Long, ms: Long): Long? = if (ms <= 0 || bytes < 0) null else bytes * 8_000 / ms
}
