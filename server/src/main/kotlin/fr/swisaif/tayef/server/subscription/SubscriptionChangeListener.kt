package fr.swisaif.tayef.server.subscription

/**
 * Prévenu quand l'abonnement d'un compte change (ticket #164) : la synchronisation du catalogue doit s'arrêter **avant**
 * toute écriture de l'abonnement (elle tient des verrous sur sa ligne pendant le téléchargement : l'écriture attendrait la
 * fin), et repartir **après**.
 */
interface SubscriptionChangeListener {
    /**
     * Avant `put` ou `delete` de l'abonnement, ou la suppression du compte (#216) : arrête la synchronisation en cours du
     * compte et attend qu'elle ait rendu ses verrous.
     */
    suspend fun beforeChange(accountId: Long)

    /** Après un enregistrement : lance une synchronisation (regroupée avec une éventuelle synchronisation en cours). */
    fun afterSaved(accountId: Long)
}

/** Identifiants déchiffrés d'un abonnement et son identifiant de source, lus ensemble (**secret** : affichage masqué). */
class SubscriptionSource(val credentials: XtreamCredentials, val sourceId: String) {
    override fun toString(): String = "SubscriptionSource(<masqué>)"
}
