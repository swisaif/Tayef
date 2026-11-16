package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.player.PlayerPrefs
import fr.swisaif.tayef.domain.player.SubtitleStyle
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Préférences persistantes, distinctes de l'instantané de session : lecture (audio, sous-titres, style, vitesse,
 * format, sauts), seuil « regardé » et dernière section utilisée. Elles survivent à une absence longue (maître 3.19).
 */
class AppSettings(private val store: DataStore<Preferences>) {

    private object Keys {
        val subtitleMode = stringPreferencesKey("player_subtitle_mode")
        val subtitleLanguage = stringPreferencesKey("player_subtitle_language")
        val audioLanguage = stringPreferencesKey("player_audio_language")
        val subtitleSize = stringPreferencesKey("player_subtitle_size")
        val subtitleColor = stringPreferencesKey("player_subtitle_color")
        val subtitleBackground = stringPreferencesKey("player_subtitle_background")
        val subtitleEdge = stringPreferencesKey("player_subtitle_edge")
        val subtitlePosition = stringPreferencesKey("player_subtitle_position")
        val speed = floatPreferencesKey("player_speed")
        val aspect = stringPreferencesKey("player_aspect")
        val seekBack = longPreferencesKey("player_seek_back_ms")
        val seekForward = longPreferencesKey("player_seek_forward_ms")
        val autoplayNext = booleanPreferencesKey("player_autoplay_next")
        val videoQualityHeight = intPreferencesKey("player_video_quality_height")
        val watchedThreshold = intPreferencesKey("watched_threshold_percent")
        val lastSection = stringPreferencesKey("last_section")
        val startupSound = booleanPreferencesKey("startup_sound_enabled")
        val navigationSound = booleanPreferencesKey("navigation_sound_enabled")
        val otherLanguagesShown = booleanPreferencesKey("catalog_other_languages_shown")
        val expiryReminderDay = longPreferencesKey("expiry_reminder_day")
        fun sourceOrder(type: ContentType) = booleanPreferencesKey("browse_source_order_${type.name.lowercase()}")
    }

    val player: Flow<PlayerPrefs> = store.data.map { it.toPlayerPrefs() }.distinctUntilChanged()

    suspend fun updatePlayer(transform: (PlayerPrefs) -> PlayerPrefs) {
        store.edit { prefs ->
            val updated = transform(prefs.toPlayerPrefs())
            prefs[Keys.subtitleMode] = updated.subtitleMode.name
            updated.subtitleLanguage?.let { prefs[Keys.subtitleLanguage] = it } ?: prefs.remove(Keys.subtitleLanguage)
            updated.audioLanguage?.let { prefs[Keys.audioLanguage] = it } ?: prefs.remove(Keys.audioLanguage)
            prefs[Keys.subtitleSize] = updated.subtitleStyle.size.name
            prefs[Keys.subtitleColor] = updated.subtitleStyle.color.name
            prefs[Keys.subtitleBackground] = updated.subtitleStyle.background.name
            prefs[Keys.subtitleEdge] = updated.subtitleStyle.edge.name
            prefs[Keys.subtitlePosition] = updated.subtitleStyle.position.name
            prefs[Keys.speed] = updated.speed
            prefs[Keys.aspect] = updated.aspect.name
            prefs[Keys.seekBack] = updated.seekBackMs
            prefs[Keys.seekForward] = updated.seekForwardMs
            prefs[Keys.autoplayNext] = updated.autoplayNext
            updated.videoQualityHeight?.takeIf { it > 0 }?.let { prefs[Keys.videoQualityHeight] = it }
                ?: prefs.remove(Keys.videoQualityHeight)
        }
    }

    /** Seuil « regardé » en pourcentage, borné de 80 à 99 (défaut 92). */
    val watchedThresholdPercent: Flow<Int> = store.data
        .map { WatchedPolicy.clampPercent(it[Keys.watchedThreshold] ?: WatchedPolicy.DEFAULT_THRESHOLD_PERCENT) }
        .distinctUntilChanged()

    suspend fun setWatchedThreshold(percent: Int) {
        store.edit { it[Keys.watchedThreshold] = WatchedPolicy.clampPercent(percent) }
    }

    /** Dernière section utilisée : focus initial de l'Accueil, préférence distincte de l'instantané. */
    val lastSection: Flow<String?> = store.data.map { it[Keys.lastSection] }.distinctUntilChanged()

    suspend fun setLastSection(section: String) {
        store.edit { it[Keys.lastSection] = section }
    }

    /** Réglage « Son au démarrage » : activé par défaut ; ne concerne que l'introduction, jamais les contenus. */
    val startupSoundEnabled: Flow<Boolean> = store.data.map { it[Keys.startupSound] ?: true }.distinctUntilChanged()

    suspend fun setStartupSoundEnabled(enabled: Boolean) {
        store.edit { it[Keys.startupSound] = enabled }
    }

    /** Réglage « Son de navigation » (ticket #33) : bip discret à chaque déplacement du focus ; activé par défaut. */
    val navigationSoundEnabled: Flow<Boolean> = store.data.map { it[Keys.navigationSound] ?: true }.distinctUntilChanged()

    suspend fun setNavigationSoundEnabled(enabled: Boolean) {
        store.edit { it[Keys.navigationSound] = enabled }
    }

    /**
     * Réglage « Films et séries dans d'autres langues » (ticket #108) : **masqués par défaut**. Le français, l'anglais et
     * l'arabe restent toujours affichés, comme les contenus sans langue indiquée dans leur titre.
     */
    val otherLanguagesShown: Flow<Boolean> = store.data.map { it[Keys.otherLanguagesShown] ?: false }.distinctUntilChanged()

    suspend fun setOtherLanguagesShown(shown: Boolean) {
        store.edit { it[Keys.otherLanguagesShown] = shown }
    }

    /** Sections (films, séries) affichées dans l'ordre de la source plutôt que par ajouts récents (ticket #93). */
    /** Jour local du dernier rappel d'expiration montré (ticket #96), ou `null`. */
    suspend fun expiryReminderDay(): Long? = store.data.first()[Keys.expiryReminderDay]

    suspend fun setExpiryReminderDay(day: Long) {
        store.edit { it[Keys.expiryReminderDay] = day }
    }

    val sourceOrderTypes: Flow<Set<ContentType>> = store.data
        .map { prefs -> ContentType.entries.filterTo(LinkedHashSet()) { prefs[Keys.sourceOrder(it)] == true } }
        .distinctUntilChanged()

    suspend fun setSourceOrder(type: ContentType, enabled: Boolean) {
        store.edit { if (enabled) it[Keys.sourceOrder(type)] = true else it.remove(Keys.sourceOrder(type)) }
    }

    private fun Preferences.toPlayerPrefs(): PlayerPrefs {
        val defaults = PlayerPrefs()
        return PlayerPrefs(
            subtitleMode = enumOf(this[Keys.subtitleMode], defaults.subtitleMode),
            subtitleLanguage = this[Keys.subtitleLanguage],
            audioLanguage = this[Keys.audioLanguage],
            subtitleStyle = SubtitleStyle(
                size = enumOf(this[Keys.subtitleSize], defaults.subtitleStyle.size),
                color = enumOf(this[Keys.subtitleColor], defaults.subtitleStyle.color),
                background = enumOf(this[Keys.subtitleBackground], defaults.subtitleStyle.background),
                edge = enumOf(this[Keys.subtitleEdge], defaults.subtitleStyle.edge),
                position = enumOf(this[Keys.subtitlePosition], defaults.subtitleStyle.position),
            ),
            speed = (this[Keys.speed] ?: defaults.speed).takeIf { it in PlayerPrefs.SPEEDS } ?: defaults.speed,
            aspect = enumOf(this[Keys.aspect], defaults.aspect),
            seekBackMs = this[Keys.seekBack] ?: defaults.seekBackMs,
            seekForwardMs = this[Keys.seekForward] ?: defaults.seekForwardMs,
            autoplayNext = this[Keys.autoplayNext] ?: defaults.autoplayNext,
            videoQualityHeight = this[Keys.videoQualityHeight]?.takeIf { it > 0 },
        )
    }

    private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
