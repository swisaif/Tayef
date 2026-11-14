package fr.swisaif.tayef.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.splash.SoundOutcome
import fr.swisaif.tayef.domain.splash.StartupSound
import fr.swisaif.tayef.domain.splash.StartupSoundPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Son de démarrage `R.raw.tayef_startup_v2` joué avec [MediaPlayer] (le lecteur Media3 reste réservé à la lecture
 * des contenus : un seul player de contenu actif).
 *
 * - volume du système respecté (flux média, aucun `setVolume`) ;
 * - focus audio « transitoire, atténuable » : aucune autre lecture n'est interrompue, et si une musique est déjà en
 *   cours ou si le focus est refusé, le son n'est simplement pas joué ;
 * - perte de focus, fin de lecture ou [release] : arrêt, abandon du focus et libération du lecteur ;
 * - ressource illisible : journal sans donnée sensible et démarrage sans son, jamais d'exception.
 *
 * À créer et à utiliser depuis le thread principal.
 */
class AndroidStartupSound(context: Context) : StartupSound {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val ready = CompletableDeferred<Boolean>()

    private var player: MediaPlayer? = null
    private var prepared = false
    private var released = false
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) release()
    }

    override fun prepare() {
        if (player != null || released) return
        try {
            val mediaPlayer = MediaPlayer()
            player = mediaPlayer
            mediaPlayer.setAudioAttributes(ATTRIBUTES)
            appContext.resources.openRawResourceFd(R.raw.tayef_startup_v2).use { descriptor ->
                mediaPlayer.setDataSource(descriptor.fileDescriptor, descriptor.startOffset, descriptor.length)
            }
            mediaPlayer.setOnPreparedListener {
                prepared = true
                ready.complete(true)
            }
            mediaPlayer.setOnCompletionListener { release() }
            mediaPlayer.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "Son de démarrage indisponible (what=$what, extra=$extra)")
                release()
                true
            }
            mediaPlayer.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Son de démarrage indisponible : ${e.javaClass.simpleName}")
            release()
        }
    }

    override suspend fun awaitReady(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) { ready.await() } == true

    override fun play(): SoundOutcome {
        val mediaPlayer = player
        val manager = audioManager
        if (released || mediaPlayer == null || manager == null) return SoundOutcome.UNAVAILABLE

        // Avant toute demande de focus : une musique déjà en cours ne doit être ni coupée ni couverte.
        val otherAudioActive = manager.isMusicActive
        val focusGranted = prepared && !otherAudioActive && requestFocus(manager)
        val outcome = StartupSoundPolicy.evaluate(prepared, otherAudioActive, focusGranted)
        if (outcome != SoundOutcome.PLAYED) {
            release()
            return outcome
        }
        return try {
            mediaPlayer.start()
            SoundOutcome.PLAYED
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Lecture du son de démarrage impossible")
            release()
            SoundOutcome.UNAVAILABLE
        }
    }

    override fun release() {
        if (released) return
        released = true
        ready.complete(false)
        val mediaPlayer = player
        player = null
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying) mediaPlayer.stop()
            } catch (_: IllegalStateException) {
                // Lecteur déjà dans un état terminal : rien à arrêter.
            }
            mediaPlayer.release()
        }
        abandonFocus()
    }

    private fun requestFocus(manager: AudioManager): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTRIBUTES)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = request
            manager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { manager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(focusListener)
        }
    }

    private companion object {
        const val TAG = "StartupSound"

        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
