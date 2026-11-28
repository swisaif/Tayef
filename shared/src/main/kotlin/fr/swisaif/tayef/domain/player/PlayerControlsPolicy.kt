package fr.swisaif.tayef.domain.player

object PlayerControlsPolicy {
    /** Délai d'inactivité avant le masquage de la barre : constante unique et centralisée (maître 3.13). */
    const val HIDE_DELAY_MS = 5_000L

    /** Après la dernière touche sur la barre de progression, le déplacement est considéré comme terminé. */
    const val SCRUB_SETTLE_MS = 1_000L
}

/** État de la barre de contrôles ; la lecture seule de l'image est l'état par défaut. */
data class ControlsState(
    val visible: Boolean = false,
    val panelOpen: Boolean = false,
    val scrubbing: Boolean = false,
    val lastInteractionAtMs: Long = 0L,
)

/** Effet d'un appui sur Retour dans le lecteur : panneau, puis barre, puis sortie (maître 3.13). */
enum class BackOutcome { CLOSE_PANEL, HIDE_BAR, EXIT_PLAYER }

/** Transitions pures de la barre : testables avec une horloge virtuelle. */
object ControlsReducer {

    /** Toute touche réaffiche la barre et relance le délai. */
    fun interaction(state: ControlsState, nowMs: Long): ControlsState =
        state.copy(visible = true, lastInteractionAtMs = nowMs)

    fun hide(state: ControlsState): ControlsState =
        if (state.panelOpen) state else state.copy(visible = false, scrubbing = false)

    fun openPanel(state: ControlsState, nowMs: Long): ControlsState =
        state.copy(visible = true, panelOpen = true, lastInteractionAtMs = nowMs)

    /**
     * À la fermeture du panneau, le délai de masquage repart. [keepBarVisible] faux (direct) : la liste des chaînes
     * rend la main à l'image seule, sans bannière réaffichée.
     */
    fun closePanel(state: ControlsState, nowMs: Long, keepBarVisible: Boolean = true): ControlsState =
        state.copy(visible = keepBarVisible, panelOpen = false, lastInteractionAtMs = nowMs)

    fun scrub(state: ControlsState, active: Boolean, nowMs: Long): ControlsState =
        state.copy(visible = true, scrubbing = active, lastInteractionAtMs = nowMs)

    /** Instant de masquage prévu ; `null` si la barre est masquée, un panneau ouvert ou un déplacement en cours. */
    fun hideDueAtMs(state: ControlsState, hideDelayMs: Long = PlayerControlsPolicy.HIDE_DELAY_MS): Long? =
        if (!state.visible || state.panelOpen || state.scrubbing) null else state.lastInteractionAtMs + hideDelayMs

    fun tick(
        state: ControlsState,
        nowMs: Long,
        hideDelayMs: Long = PlayerControlsPolicy.HIDE_DELAY_MS,
    ): ControlsState {
        val due = hideDueAtMs(state, hideDelayMs) ?: return state
        return if (nowMs >= due) hide(state) else state
    }

    fun backOutcome(state: ControlsState): BackOutcome = when {
        state.panelOpen -> BackOutcome.CLOSE_PANEL
        state.visible -> BackOutcome.HIDE_BAR
        else -> BackOutcome.EXIT_PLAYER
    }

    fun applyBack(state: ControlsState, nowMs: Long): ControlsState = when (backOutcome(state)) {
        BackOutcome.CLOSE_PANEL -> closePanel(state, nowMs)
        BackOutcome.HIDE_BAR -> hide(state)
        BackOutcome.EXIT_PLAYER -> state
    }
}
