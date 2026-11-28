package fr.swisaif.tayef.domain.player

import java.util.Locale

/** Politique de sous-titres mémorisée : aucun choix explicite (arabe automatique), « désactivés » ou une langue. */
enum class SubtitleMode { AUTO_ARABIC, OFF, LANGUAGE }

/** Piste audio ou de sous-titres réellement annoncée par le lecteur ; jamais fabriquée. */
data class TrackOption(
    val id: String,
    val language: String?,
    val label: String?,
    val mimeType: String? = null,
    val channelCount: Int? = null,
    val isSelected: Boolean = false,
    val isSupported: Boolean = true,
)

/** Sélection déterministe des pistes, arabe en tête (D4, maître 3.8). */
object ArabicTrackPolicy {

    private val ARABIC_LATIN_TOKENS = setOf("ar", "ara")
    private val NO_LANGUAGE = setOf("", "und", "zxx", "mis", "mul")
    private val DIACRITICS = "[\\u064B-\\u065F\\u0670\\u0640]".toRegex()
    private val NON_LETTERS = "[^\\p{L}]+".toRegex()

    /** « ar-SA » → « ar », « ARA » → « ara » ; `null` si la langue est absente ou indéterminée. */
    fun primaryLanguage(tag: String?): String? {
        val primary = tag?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-')?.substringBefore('-').orEmpty()
        return primary.takeUnless { it in NO_LANGUAGE }
    }

    /** Langue annoncée `ar` / `ara`, ou libellé arabe (« Arabic », « Arabe », « العربية »). */
    fun isArabic(language: String?, label: String?): Boolean {
        if (primaryLanguage(language) in ARABIC_LATIN_TOKENS) return true
        val tokens = label.orEmpty().replace(DIACRITICS, "").lowercase(Locale.ROOT).split(NON_LETTERS).filter { it.isNotEmpty() }
        return tokens.any {
            it in ARABIC_LATIN_TOKENS || it.startsWith("arab") || it.startsWith("عرب") || it.startsWith("العرب")
        }
    }

    /** Arabe d'abord, puis l'ordre d'origine (tri stable). */
    fun sortForDisplay(options: List<TrackOption>): List<TrackOption> =
        options.sortedBy { if (isArabic(it.language, it.label)) 0 else 1 }

    /**
     * Piste de sous-titres à activer au démarrage d'une lecture, ou `null` (aucun sous-titre) :
     * - [SubtitleMode.OFF] : choix explicite, rien n'est activé ;
     * - [SubtitleMode.LANGUAGE] : la langue mémorisée si elle existe, sinon l'arabe s'il existe ;
     * - [SubtitleMode.AUTO_ARABIC] : la première piste arabe annoncée.
     */
    fun initialSubtitle(options: List<TrackOption>, mode: SubtitleMode, language: String?): TrackOption? {
        val usable = options.filter { it.isSupported }
        return when (mode) {
            SubtitleMode.OFF -> null
            SubtitleMode.LANGUAGE -> {
                val wanted = primaryLanguage(language)
                usable.firstOrNull { wanted != null && primaryLanguage(it.language) == wanted }
                    ?: usable.firstOrNull { isArabic(it.language, it.label) }
            }
            SubtitleMode.AUTO_ARABIC -> usable.firstOrNull { isArabic(it.language, it.label) }
        }
    }

    /** Piste audio de la langue mémorisée, si elle existe ; sinon le lecteur garde son choix par défaut. */
    fun preferredAudio(options: List<TrackOption>, language: String?): TrackOption? {
        val wanted = primaryLanguage(language) ?: return null
        return options.firstOrNull { it.isSupported && primaryLanguage(it.language) == wanted }
    }
}

/** Libellés techniques neutres (« AAC 5.1 ») ; le nom de langue est localisé par l'interface. */
object TrackLabels {

    fun codecName(mimeType: String?): String? = when (mimeType?.lowercase(Locale.ROOT)) {
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
        "audio/mpeg", "audio/mpeg-l2" -> "MP3"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/true-hd" -> "TrueHD"
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.hd;profile=lbr" -> "DTS"
        else -> null
    }

    fun channelLayout(count: Int?): String? = when {
        count == null || count <= 0 -> null
        count == 1 -> "1.0"
        count == 2 -> "2.0"
        count == 6 -> "5.1"
        count == 8 -> "7.1"
        else -> "$count ch"
    }

    /** « AAC 5.1 », « AC-3 », « 2.0 » ou `null` si rien n'est connu. */
    fun audioDetail(mimeType: String?, channelCount: Int?): String? =
        listOfNotNull(codecName(mimeType), channelLayout(channelCount)).joinToString(" ").ifEmpty { null }
}
