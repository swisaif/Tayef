package fr.swisaif.tayef.domain.splash

/**
 * Image de l'introduction à un instant donné : valeurs de 0 à 1, calculées sans type Android pour être testées en JVM.
 *
 * @property sweep position du reflet (0 = bord gauche, 1 = bord droit du logo) ; `null` hors de la traversée.
 * @property glow intensité de la légère lueur qui accompagne la traversée.
 */
data class SplashFrame(
    val logoAlpha: Float,
    val logoScale: Float,
    val nameAlpha: Float,
    val taglineAlpha: Float,
    val creditAlpha: Float,
    val sweep: Float?,
    val glow: Float,
)

/**
 * Chronologie de l'introduction (≈ 2 s). Le reflet traverse le logo de 0,2 s à 0,9 s, l'intervalle où l'énergie du
 * son `tayef_startup_v2` monte puis culmine (vérifié sur le fichier par `StartupSoundResourceTest`).
 * Aucun effet en boucle : tout se joue une seule fois, de 0 à [TOTAL_MS]. L'image de [TOTAL_MS] est l'image finale
 * ([settled]) : logo fixe, sans reflet ni lueur ; elle reste affichée tant que le chargement continue, puis l'hôte
 * fond vers l'application ([HANDOFF_MS]). L'introduction n'a donc pas de fondu de sortie propre : un logo qui
 * s'éteindrait puis reviendrait serait un clignotement.
 */
object SplashTimeline {
    const val TOTAL_MS = 2_000L

    /**
     * Fenêtre de préparation : durée maximale, depuis l'affichage de l'introduction, pendant laquelle l'application
     * attend les données utiles à l'écran suivant. Au-delà, l'interface s'affiche avec ce qui est disponible (cache,
     * données déjà reçues) et la synchronisation continue en arrière-plan ; sans aucune donnée, un écran de chargement
     * sobre prend le relais (voir `StartupPhase.WaitingForData`). Jamais un délai ajouté : le chargement démarre dès
     * la décision de démarrage, bien avant l'affichage.
     */
    const val PREPARATION_WINDOW_MS = 4_000L

    const val LOGO_FADE_START_MS = 0L
    const val LOGO_FADE_END_MS = 500L

    const val SWEEP_START_MS = 200L
    const val SWEEP_END_MS = 900L

    const val GLOW_END_MS = 1_100L

    const val NAME_FADE_START_MS = 300L
    const val NAME_FADE_END_MS = 800L

    const val TAGLINE_FADE_START_MS = 900L
    const val TAGLINE_FADE_END_MS = 1_300L

    const val CREDIT_FADE_START_MS = 1_100L
    const val CREDIT_FADE_END_MS = 1_500L

    /** Fondu d'entrée de l'application une fois l'introduction (ou la préparation) terminée. */
    const val HANDOFF_MS = 250

    /** Le son ne démarre que si la ressource est prête dans ce délai : l'animation n'attend jamais davantage. */
    const val SOUND_READY_TIMEOUT_MS = 500L

    /** Retour ou OK ignorés pendant ce délai : le relâchement de la touche qui a lancé l'application ne doit pas passer l'intro. */
    const val SKIP_GUARD_MS = 500L

    /** Image finale, fixe : logo, nom, phrase et signature visibles ; ni reflet, ni lueur, ni fondu. */
    val settled = SplashFrame(
        logoAlpha = 1f, logoScale = 1f, nameAlpha = 1f, taglineAlpha = 1f, creditAlpha = 1f,
        sweep = null, glow = 0f,
    )

    /** Image à l'instant [elapsedMs] ; sans animation ([reducedMotion]) : image finale fixe, sans reflet, lueur ni fondu. */
    fun frame(elapsedMs: Float, reducedMotion: Boolean): SplashFrame {
        if (reducedMotion) return settled
        val t = elapsedMs.coerceIn(0f, TOTAL_MS.toFloat())
        val logo = easeOut(span(t, LOGO_FADE_START_MS, LOGO_FADE_END_MS))
        return SplashFrame(
            logoAlpha = logo,
            logoScale = 0.94f + 0.06f * logo,
            nameAlpha = easeOut(span(t, NAME_FADE_START_MS, NAME_FADE_END_MS)),
            taglineAlpha = easeOut(span(t, TAGLINE_FADE_START_MS, TAGLINE_FADE_END_MS)),
            creditAlpha = easeOut(span(t, CREDIT_FADE_START_MS, CREDIT_FADE_END_MS)),
            sweep = sweepAt(t),
            glow = glowAt(t),
        )
    }

    /** Position du reflet, de gauche à droite dans les deux langues (le logo n'est jamais retourné en RTL). */
    fun sweepAt(elapsedMs: Float): Float? =
        if (elapsedMs < SWEEP_START_MS || elapsedMs > SWEEP_END_MS) null
        else smooth(span(elapsedMs, SWEEP_START_MS, SWEEP_END_MS))

    /** Lueur en cloche : monte avec le reflet, culmine au milieu de la traversée, retombe avant [GLOW_END_MS]. */
    fun glowAt(elapsedMs: Float): Float {
        val mid = (SWEEP_START_MS + SWEEP_END_MS) / 2f
        return when {
            elapsedMs <= SWEEP_START_MS || elapsedMs >= GLOW_END_MS -> 0f
            elapsedMs <= mid -> smooth((elapsedMs - SWEEP_START_MS) / (mid - SWEEP_START_MS))
            else -> 1f - smooth((elapsedMs - mid) / (GLOW_END_MS - mid))
        }
    }

    private fun span(t: Float, start: Long, end: Long): Float = ((t - start) / (end - start)).coerceIn(0f, 1f)

    private fun smooth(x: Float): Float = x * x * (3f - 2f * x)

    private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x)
}

/**
 * Géométrie du reflet, indépendante de la direction d'écriture : toujours de gauche à droite, en arabe comme en
 * français. Au début et à la fin, la bande est entièrement hors du logo : aucune lumière n'apparaît ni ne disparaît
 * brusquement.
 */
object SweepGeometry {
    const val BAND_FRACTION = 0.34f

    fun bandWidth(logoWidthPx: Float): Float = logoWidthPx * BAND_FRACTION

    fun centerX(sweep: Float, logoWidthPx: Float): Float {
        val band = bandWidth(logoWidthPx)
        return -band + (logoWidthPx + 2f * band) * sweep
    }
}

object SplashTypography {
    /** Espacement des lettres du nom : réservé au latin, nul en arabe (il casserait la liaison des lettres). */
    fun nameLetterSpacingSp(rtl: Boolean): Float = if (rtl) 0f else 6f
}