package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.parental.PinAttempts
import fr.swisaif.tayef.domain.parental.PinHash
import fr.swisaif.tayef.domain.parental.PinHasher
import fr.swisaif.tayef.domain.parental.PinRules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Résultat d'une saisie du code (ticket #86). */
sealed interface PinCheck {
    /** Bon code : la session est déverrouillée. */
    data object Ok : PinCheck

    /** Mauvais code ; [blockedMs] > 0 : nouvel essai possible seulement après cette attente. */
    data class Wrong(val blockedMs: Long) : PinCheck

    /** Trop d'erreurs : aucun essai n'est compté avant [remainingMs]. */
    data class Blocked(val remainingMs: Long) : PinCheck

    /** Aucun code n'est défini. */
    data object NoPin : PinCheck
}

/**
 * Contrôle parental local (ticket #86) : code PIN **de l'appareil** (empreinte salée, jamais le code), essais limités avec
 * attente croissante (persistés), catégories verrouillées **par source** ([LockedCategoriesStore]) et déverrouillage **pour
 * la session** : en mémoire seulement, remis à zéro au passage en arrière-plan ([lock]) et à chaque démarrage.
 *
 * Sans code, rien n'est verrouillé ni imposé. Code oublié ([forget]) : le code, les essais et **tous les verrous** sont
 * effacés ensemble, jamais l'un sans l'autre.
 */
class ParentalControl(
    private val store: DataStore<Preferences>,
    val lockedCategories: LockedCategoriesStore,
    private val clock: Clock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private object Keys {
        val salt = stringPreferencesKey("parental_pin_salt")
        val hash = stringPreferencesKey("parental_pin_hash")
        val iterations = intPreferencesKey("parental_pin_iterations")
        val failures = intPreferencesKey("parental_pin_failures")
        val blockedUntil = longPreferencesKey("parental_pin_blocked_until")
    }

    private val _unlocked = MutableStateFlow(false)

    /** Vrai après un bon code, jusqu'au prochain passage en arrière-plan ou démarrage. */
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    /** Un code est défini. */
    val hasPin: Flow<Boolean> = store.data.map { it[Keys.hash] != null }.distinctUntilChanged()

    /**
     * Catégories effectivement verrouillées de [sourceId] : vide sans code ou une fois la session déverrouillée. C'est ce
     * que le catalogue exclut.
     */
    fun effectiveLocks(sourceId: String): Flow<Map<ContentType, Set<String>>> =
        combine(hasPin, unlocked, lockedCategories.observe(sourceId)) { has, open, locks -> if (!has || open) emptyMap() else locks }
            .distinctUntilChanged()

    /** Vérifie [pin] en respectant l'attente imposée ; un bon code déverrouille la session et remet les essais à zéro. */
    suspend fun check(pin: String): PinCheck = withContext(io) {
        val prefs = store.data.first()
        val stored = prefs.storedPin() ?: return@withContext PinCheck.NoPin
        val attempts = PinAttempts(prefs[Keys.failures] ?: 0, prefs[Keys.blockedUntil] ?: 0L)
        val now = clock.nowMs()
        attempts.remainingMs(now).takeIf { it > 0 }?.let { return@withContext PinCheck.Blocked(it) }
        if (PinHasher.matches(pin, stored)) {
            store.edit {
                it.remove(Keys.failures)
                it.remove(Keys.blockedUntil)
            }
            _unlocked.value = true
            PinCheck.Ok
        } else {
            val next = attempts.afterFailure(now)
            store.edit {
                it[Keys.failures] = next.failures
                it[Keys.blockedUntil] = next.blockedUntilMs
            }
            PinCheck.Wrong(next.remainingMs(now))
        }
    }

    /**
     * Définit ou remplace le code. L'appelant a vérifié le code actuel (ou il n'y en avait pas) : la session reste
     * déverrouillée, comme après un bon code.
     */
    suspend fun setPin(pin: String) {
        require(PinRules.isValid(pin)) { "Code invalide" }
        val created = withContext(io) { PinHasher.create(pin) }
        store.edit {
            it[Keys.salt] = created.salt
            it[Keys.hash] = created.hash
            it[Keys.iterations] = created.iterations
            it.remove(Keys.failures)
            it.remove(Keys.blockedUntil)
        }
        _unlocked.value = true
    }

    /** Supprime le code (après vérification par l'appelant) : sans code, les verrous n'ont plus de sens et sont effacés. */
    suspend fun removePin() = forget()

    /** Code oublié : code, essais et verrous de toutes les sources effacés ensemble ; rien n'est plus verrouillé. */
    suspend fun forget() {
        store.edit {
            it.remove(Keys.salt)
            it.remove(Keys.hash)
            it.remove(Keys.iterations)
            it.remove(Keys.failures)
            it.remove(Keys.blockedUntil)
        }
        lockedCategories.clearAll()
        _unlocked.value = false
    }

    /** Fin de session (arrière-plan, Home) : il faudra de nouveau le code. */
    fun lock() {
        _unlocked.value = false
    }

    private fun Preferences.storedPin(): PinHash? {
        val hash = this[Keys.hash] ?: return null
        return PinHash(this[Keys.salt] ?: return null, hash, this[Keys.iterations] ?: return null)
    }
}
