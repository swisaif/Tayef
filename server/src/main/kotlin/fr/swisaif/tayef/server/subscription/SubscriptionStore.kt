package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.server.catalog.CATALOG_TABLES
import java.sql.ResultSet
import java.sql.Timestamp
import javax.sql.DataSource

/** Ligne de l'abonnement d'un compte : contenu chiffré, identifiant de source et ce que le fournisseur a annoncé. */
class StoredSubscription(
    val sealed: SealedCredentials,
    val sourceId: String,
    val updatedAtMs: Long,
    val checkedAtMs: Long?,
    val expiresAtMs: Long?,
    val maxConnections: Int?,
)

/** Abonnement Xtream chiffré en base (tickets #160 et #163), uniquement par requêtes paramétrées ; ne voit jamais le texte clair. */
class SubscriptionStore(private val dataSource: DataSource) {

    /**
     * Enregistre ou remplace l'abonnement du compte. Le nonce de la ligne est toujours celui de [sealed], jamais l'ancien ;
     * [sourceId] est celui que l'appelant a décidé de garder ou de renouveler.
     */
    fun put(accountId: Long, sealed: SealedCredentials, sourceId: String, info: ProviderInfo, nowMs: Long) {
        dataSource.connection.use { c ->
            c.autoCommit = false
            try {
                // Autre source (autre serveur ou autre utilisateur) : l'ancienne copie du catalogue est supprimée avant que
                // l'identifiant change (elle référence l'ancien) ; même source : rien n'est touché (#164).
                val previous = c.prepareStatement("SELECT source_id FROM xtream_subscription WHERE account_id = ? FOR UPDATE").use { st ->
                    st.setLong(1, accountId)
                    st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
                }
                if (previous != null && previous != sourceId) deleteCatalog(c, previous)
                c.prepareStatement(
                    "INSERT INTO xtream_subscription (account_id, key_version, nonce, ciphertext, created_at, updated_at, " +
                        "source_id, checked_at, expires_at, max_connections) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                        "ON CONFLICT (account_id) DO UPDATE SET key_version = EXCLUDED.key_version, nonce = EXCLUDED.nonce, " +
                        "ciphertext = EXCLUDED.ciphertext, updated_at = EXCLUDED.updated_at, source_id = EXCLUDED.source_id, " +
                        "checked_at = EXCLUDED.checked_at, expires_at = EXCLUDED.expires_at, max_connections = EXCLUDED.max_connections",
                ).use { st ->
                    st.setLong(1, accountId)
                    st.setInt(2, sealed.keyVersion)
                    st.setBytes(3, sealed.nonce)
                    st.setBytes(4, sealed.ciphertext)
                    st.setTimestamp(5, Timestamp(nowMs))
                    st.setTimestamp(6, Timestamp(nowMs))
                    st.setString(7, sourceId)
                    st.setTimestamp(8, Timestamp(nowMs))
                    st.setTimestamp(9, info.expiresAtMs?.let { Timestamp(it) })
                    if (info.maxConnections != null) st.setInt(10, info.maxConnections) else st.setNull(10, java.sql.Types.INTEGER)
                    st.executeUpdate()
                }
                c.commit()
            } catch (e: Throwable) {
                c.rollback()
                throw e
            }
        }
    }

    private fun deleteCatalog(c: java.sql.Connection, sourceId: String) {
        CATALOG_TABLES.forEach { table ->
            c.prepareStatement("DELETE FROM $table WHERE source_id = ?").use { st ->
                st.setString(1, sourceId)
                st.executeUpdate()
            }
        }
    }

    fun get(accountId: Long): StoredSubscription? = dataSource.connection.use { c ->
        c.prepareStatement(
            "SELECT key_version, nonce, ciphertext, source_id, updated_at, checked_at, expires_at, max_connections " +
                "FROM xtream_subscription WHERE account_id = ?",
        ).use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs -> if (rs.next()) rs.subscription() else null }
        }
    }

    fun delete(accountId: Long): Boolean = dataSource.connection.use { c ->
        c.prepareStatement("DELETE FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeUpdate() == 1
        }
    }

    private fun ResultSet.subscription() = StoredSubscription(
        sealed = SealedCredentials(getInt(1), getBytes(2), getBytes(3)),
        sourceId = getString(4),
        updatedAtMs = getTimestamp(5).time,
        checkedAtMs = getTimestamp(6)?.time,
        expiresAtMs = getTimestamp(7)?.time,
        maxConnections = getInt(8).takeIf { !wasNull() },
    )
}
