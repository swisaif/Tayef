package fr.swisaif.tayef.data

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.SoundEffectConstants
import fr.swisaif.tayef.domain.input.NavigationSoundPolicy
import java.util.concurrent.atomic.AtomicInteger

/**
 * « Bip » discret de navigation à la télécommande (ticket #33) : le **son de navigation du système**
 * (`AudioManager.playSoundEffect`), qui suit le volume, le mode silencieux et le réglage « Sons des touches » d'Android,
 * sans prendre le focus audio (aucune autre lecture n'est coupée). Un seul point d'émission pour toute l'application.
 *
 * - [enabled] : réglage « Son de navigation » (Compte), activé par défaut.
 * - [suppress] : le lecteur coupe le bip tant qu'il est affiché (jamais par-dessus une vidéo).
 */
class NavigationSound(context: Context) {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val policy = NavigationSoundPolicy()
    private val suppressions = AtomicInteger(0)

    @Volatile
    var enabled: Boolean = true

    /** Le focus a été déplacé ([moved]) dans le sens d'une flèche : bip si les règles le permettent. */
    fun onFocusMove(moved: Boolean, effect: Int = SoundEffectConstants.CLICK) {
        val play = synchronized(policy) {
            policy.shouldPlay(moved, enabled, suppressions.get() > 0, SystemClock.uptimeMillis())
        }
        if (play) runCatching { audio?.playSoundEffect(effect) }
    }

    /** Coupe le bip jusqu'à l'appel de la fonction rendue (lecteur). */
    fun suppress(): () -> Unit {
        suppressions.incrementAndGet()
        var released = false
        return {
            if (!released) {
                released = true
                suppressions.decrementAndGet()
            }
        }
    }
}
