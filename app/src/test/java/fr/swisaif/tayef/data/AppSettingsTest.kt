package fr.swisaif.tayef.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.player.AspectMode
import fr.swisaif.tayef.domain.player.PlayerPrefs
import fr.swisaif.tayef.domain.player.SubtitleBackground
import fr.swisaif.tayef.domain.player.SubtitleColor
import fr.swisaif.tayef.domain.player.SubtitleEdge
import fr.swisaif.tayef.domain.player.SubtitleMode
import fr.swisaif.tayef.domain.player.SubtitlePosition
import fr.swisaif.tayef.domain.player.SubtitleSize
import fr.swisaif.tayef.domain.player.SubtitleStyle
import fr.swisaif.tayef.testutil.DataStoreFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Préférences persistantes (DataStore réel sur fichier temporaire) : seuil « regardé » borné 80–99, préférences de
 * lecture (aller-retour, valeurs corrompues ⇒ valeurs par défaut) et dernière section utilisée.
 */
class AppSettingsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var fixture: DataStoreFixture
    private lateinit var settings: AppSettings

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "settings")
        settings = AppSettings(fixture.store)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    /** Préférences de lecture dont TOUS les champs diffèrent des valeurs par défaut. */
    private val custom = PlayerPrefs(
        subtitleMode = SubtitleMode.LANGUAGE,
        subtitleLanguage = "fr",
        audioLanguage = "ar",
        subtitleStyle = SubtitleStyle(
            size = SubtitleSize.EXTRA_LARGE,
            color = SubtitleColor.YELLOW,
            background = SubtitleBackground.SOLID,
            edge = EDGE_NON_DEFAULT,
            position = SubtitlePosition.HIGH,
        ),
        speed = 1.5f,
        aspect = AspectMode.RATIO_16_9,
        seekBackMs = 15_000,
        seekForwardMs = 45_000,
        autoplayNext = false,
        videoQualityHeight = 720,
    )

    /**
     * Remplace dans le DataStore l'unique valeur égale à [old] par [new] (même type) : la clé est DÉCOUVERTE par sa
     * valeur, jamais devinée, pour que le test échoue si la valeur n'était pas réellement persistée.
     */
    private suspend fun overwriteStoredValue(old: Any, new: Any) {
        val key = fixture.store.data.first().asMap().entries.single { it.value == old }.key
        fixture.store.edit { prefs ->
            when (new) {
                is String -> prefs[stringPreferencesKey(key.name)] = new
                is Float -> prefs[floatPreferencesKey(key.name)] = new
                is Int -> prefs[intPreferencesKey(key.name)] = new
                is Long -> prefs[longPreferencesKey(key.name)] = new
                else -> error("type non géré : ${new::class}")
            }
        }
    }

    // ---------------------------------------------------------------- Seuil « regardé »

    @Test
    fun `watched threshold defaults to 92`() = runBlocking<Unit> {
        assertEquals(92, settings.watchedThresholdPercent.first())
    }

    @Test
    fun `threshold below 80 is stored as 80`() = runBlocking<Unit> {
        settings.setWatchedThreshold(50)
        assertEquals(80, settings.watchedThresholdPercent.first())
        settings.setWatchedThreshold(79)
        assertEquals(80, settings.watchedThresholdPercent.first())
        settings.setWatchedThreshold(Int.MIN_VALUE)
        assertEquals(80, settings.watchedThresholdPercent.first())
    }

    @Test
    fun `threshold above 99 is stored as 99`() = runBlocking<Unit> {
        settings.setWatchedThreshold(100)
        assertEquals(99, settings.watchedThresholdPercent.first())
        settings.setWatchedThreshold(Int.MAX_VALUE)
        assertEquals(99, settings.watchedThresholdPercent.first())
    }

    @Test
    fun `threshold inside the bounds is stored as is`() = runBlocking<Unit> {
        for (percent in listOf(80, 85, 92, 95, 99)) {
            settings.setWatchedThreshold(percent)
            assertEquals(percent, settings.watchedThresholdPercent.first())
        }
    }

    @Test
    fun `out of range value found on disk is clamped when read`() = runBlocking<Unit> {
        settings.setWatchedThreshold(85)
        overwriteStoredValue(old = 85, new = 50)
        assertEquals(80, settings.watchedThresholdPercent.first())
        overwriteStoredValue(old = 50, new = 150)
        assertEquals(99, settings.watchedThresholdPercent.first())
    }

    @Test
    fun `watched threshold survives a reopen`() = runBlocking<Unit> {
        settings.setWatchedThreshold(88)
        val reopened = AppSettings(fixture.reopen())
        assertEquals(88, reopened.watchedThresholdPercent.first())
    }

    // ---------------------------------------------------------------- Préférences de lecture

    @Test
    fun `player preferences default to PlayerPrefs defaults`() = runBlocking<Unit> {
        assertEquals(PlayerPrefs(), settings.player.first())
        val defaults = settings.player.first()
        assertEquals(SubtitleMode.AUTO_ARABIC, defaults.subtitleMode)
        assertEquals(1f, defaults.speed, 0f)
        assertEquals(10_000L, defaults.seekBackMs)
        assertEquals(30_000L, defaults.seekForwardMs)
        assertEquals(true, defaults.autoplayNext)
    }

    @Test
    fun `player preferences round trip through the DataStore`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        assertEquals(custom, settings.player.first())
    }

    @Test
    fun `player preferences survive a reopen`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        val reopened = AppSettings(fixture.reopen())
        assertEquals(custom, reopened.player.first())
    }

    @Test
    fun `a partial update keeps every other field`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        settings.updatePlayer { it.copy(speed = 2f) }
        settings.updatePlayer { it.copy(autoplayNext = true) }

        assertEquals(custom.copy(speed = 2f, autoplayNext = true), settings.player.first())
    }

    @Test
    fun `every supported speed round trips`() = runBlocking<Unit> {
        for (speed in PlayerPrefs.SPEEDS) {
            settings.updatePlayer { it.copy(speed = speed) }
            assertEquals(speed, settings.player.first().speed, 0f)
        }
    }

    @Test
    fun `video quality defaults to automatic and a manual height round trips`() = runBlocking<Unit> {
        assertNull(settings.player.first().videoQualityHeight)

        settings.updatePlayer { it.copy(videoQualityHeight = 1080) }
        assertEquals(1080, settings.player.first().videoQualityHeight)
        assertEquals(1080, AppSettings(fixture.reopen()).player.first().videoQualityHeight)
    }

    @Test
    fun `going back to automatic removes the stored height`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        settings.updatePlayer { it.copy(videoQualityHeight = null) }

        assertNull(settings.player.first().videoQualityHeight)
        assertEquals(custom.copy(videoQualityHeight = null), settings.player.first())
        assertEquals(false, fixture.store.data.first().asMap().values.any { it == 720 })
    }

    @Test
    fun `a non positive stored height reads as automatic`() = runBlocking<Unit> {
        settings.updatePlayer { it.copy(videoQualityHeight = 480) }
        overwriteStoredValue(old = 480, new = -5)
        assertNull(settings.player.first().videoQualityHeight)
    }

    @Test
    fun `a null language removes the stored language`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        settings.updatePlayer { it.copy(subtitleLanguage = null, audioLanguage = null) }

        val read = settings.player.first()
        assertNull(read.subtitleLanguage)
        assertNull(read.audioLanguage)
        assertEquals(custom.copy(subtitleLanguage = null, audioLanguage = null), read)
    }

    @Test
    fun `every subtitle mode round trips`() = runBlocking<Unit> {
        for (mode in SubtitleMode.entries) {
            settings.updatePlayer { it.copy(subtitleMode = mode) }
            assertEquals(mode, settings.player.first().subtitleMode)
        }
    }

    @Test
    fun `threshold and player preferences are independent`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        settings.setWatchedThreshold(97)
        assertEquals(custom, settings.player.first())
        assertEquals(97, settings.watchedThresholdPercent.first())

        settings.updatePlayer { it.copy(speed = 0.5f) }
        assertEquals(97, settings.watchedThresholdPercent.first())
    }

    // ---------------------------------------------------------------- Valeurs corrompues

    @Test
    fun `unknown or corrupted enum values fall back to defaults, field by field`() = runBlocking<Unit> {
        val defaults = PlayerPrefs()
        settings.updatePlayer { custom }
        assertEquals(custom, settings.player.first()) // contrôle positif : tout est bien persisté

        // (valeur stockée, valeur corrompue, lecture du champ après corruption, valeur par défaut attendue)
        overwriteStoredValue(old = "LANGUAGE", new = "NOT_A_MODE")
        assertEquals(defaults.subtitleMode, settings.player.first().subtitleMode)

        overwriteStoredValue(old = "EXTRA_LARGE", new = "HUGE")
        assertEquals(defaults.subtitleStyle.size, settings.player.first().subtitleStyle.size)

        overwriteStoredValue(old = "YELLOW", new = "PINK")
        assertEquals(defaults.subtitleStyle.color, settings.player.first().subtitleStyle.color)

        overwriteStoredValue(old = "SOLID", new = "RED")
        assertEquals(defaults.subtitleStyle.background, settings.player.first().subtitleStyle.background)

        overwriteStoredValue(old = EDGE_NON_DEFAULT.name, new = "GLOW")
        assertEquals(defaults.subtitleStyle.edge, settings.player.first().subtitleStyle.edge)

        overwriteStoredValue(old = "HIGH", new = "TOP")
        assertEquals(defaults.subtitleStyle.position, settings.player.first().subtitleStyle.position)

        overwriteStoredValue(old = "RATIO_16_9", new = "STRETCH")
        assertEquals(defaults.aspect, settings.player.first().aspect)

        // Les champs non corrompus restent intacts.
        val read = settings.player.first()
        assertEquals(custom.subtitleLanguage, read.subtitleLanguage)
        assertEquals(custom.audioLanguage, read.audioLanguage)
        assertEquals(custom.speed, read.speed, 0f)
        assertEquals(custom.seekBackMs, read.seekBackMs)
        assertEquals(custom.seekForwardMs, read.seekForwardMs)
        assertEquals(custom.autoplayNext, read.autoplayNext)
    }

    @Test
    fun `an empty enum value falls back to the default`() = runBlocking<Unit> {
        settings.updatePlayer { it.copy(subtitleMode = SubtitleMode.OFF) }
        overwriteStoredValue(old = "OFF", new = "")
        assertEquals(SubtitleMode.AUTO_ARABIC, settings.player.first().subtitleMode)
    }

    @Test
    fun `speed outside the supported list falls back to 1 point 0`() = runBlocking<Unit> {
        settings.updatePlayer { it.copy(speed = 2f) }
        assertEquals(2f, settings.player.first().speed, 0f) // contrôle positif

        // La vitesse est le seul Float du magasin : sa clé est découverte, jamais devinée.
        val speedKeyName = fixture.store.data.first().asMap().entries.single { it.value is Float }.key.name
        for (invalid in listOf(1.1f, 0f, -1f, 3f, 0.49f, Float.NaN)) {
            fixture.store.edit { it[floatPreferencesKey(speedKeyName)] = invalid }
            assertEquals("vitesse stockée $invalid", 1f, settings.player.first().speed, 0f)
        }

        // Contrôle : une vitesse valide de la liste est relue telle quelle.
        fixture.store.edit { it[floatPreferencesKey(speedKeyName)] = 0.75f }
        assertEquals(0.75f, settings.player.first().speed, 0f)
    }

    @Test
    fun `a speed written outside the list is read back as 1 point 0`() = runBlocking<Unit> {
        settings.updatePlayer { it.copy(speed = 1.1f) }
        assertEquals(1f, settings.player.first().speed, 0f)
    }

    @Test
    fun `seek durations and autoplay are read back unchanged`() = runBlocking<Unit> {
        settings.updatePlayer { it.copy(seekBackMs = 5_000, seekForwardMs = 60_000, autoplayNext = false) }
        val read = settings.player.first()
        assertEquals(5_000L, read.seekBackMs)
        assertEquals(60_000L, read.seekForwardMs)
        assertEquals(false, read.autoplayNext)
    }

    // ---------------------------------------------------------------- Dernière section

    @Test
    fun `last section is null by default`() = runBlocking<Unit> {
        assertNull(settings.lastSection.first())
    }

    @Test
    fun `last section round trips and is overwritten`() = runBlocking<Unit> {
        settings.setLastSection("MOVIES")
        assertEquals("MOVIES", settings.lastSection.first())
        settings.setLastSection("LIVE")
        assertEquals("LIVE", settings.lastSection.first())
    }

    @Test
    fun `last section survives a reopen`() = runBlocking<Unit> {
        settings.setLastSection("SERIES")
        val reopened = AppSettings(fixture.reopen())
        assertEquals("SERIES", reopened.lastSection.first())
    }

    // ---------------------------------------------------------------- Son au démarrage

    @Test
    fun `startup sound is enabled by default`() = runBlocking<Unit> {
        assertEquals(true, settings.startupSoundEnabled.first())
    }

    @Test
    fun `startup sound can be turned off and on again`() = runBlocking<Unit> {
        settings.setStartupSoundEnabled(false)
        assertEquals(false, settings.startupSoundEnabled.first())
        settings.setStartupSoundEnabled(true)
        assertEquals(true, settings.startupSoundEnabled.first())
    }

    @Test
    fun `startup sound choice survives a reopen`() = runBlocking<Unit> {
        settings.setStartupSoundEnabled(false)
        val reopened = AppSettings(fixture.reopen())
        assertEquals(false, reopened.startupSoundEnabled.first())
    }

    @Test
    fun `startup sound is independent from the player preferences and the threshold`() = runBlocking<Unit> {
        settings.updatePlayer { custom }
        settings.setWatchedThreshold(97)
        settings.setStartupSoundEnabled(false)

        assertEquals(custom, settings.player.first())
        assertEquals(97, settings.watchedThresholdPercent.first())

        settings.updatePlayer { it.copy(speed = 0.5f) }
        assertEquals(false, settings.startupSoundEnabled.first())
    }

    private companion object {
        /** Contour non par défaut (le défaut est OUTLINE). */
        val EDGE_NON_DEFAULT = SubtitleEdge.SHADOW
    }
}
