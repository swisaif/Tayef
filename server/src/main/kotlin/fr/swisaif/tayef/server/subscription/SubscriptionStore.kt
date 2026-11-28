package fr.swisaif.tayef.server.subscription

import java.sql.Timestamp
import javax.sql.DataSource

/** Ligne de l'abonnement d'un compte : contenu chiffré et dernière écriture. */
class StoredSubscription(val sealed: SealedCredentials, val updatedAtMs: Long)

/** Abonnement Xtream chiffré en base (ticket #160), uniquement par requêtes paramétrées ; ne voit jamais le texte clair. */
class SubscriptionStore(private val dataSource: DataSource) {

    /** Enregistre ou remplace l'abonnement du compte (le nonce de la ligne est toujours celui de [sealed], jamais l'ancien). */
    fun put(accountId: Long, sealed: SealedCredentials, nowMs: Long) {
        dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO xtream_subscription (account_id, key_version, nonce, ciphertext, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?) " +
                    "ON CONFLICT (account_id) DO UPDATE SET key_version = EXCLUDED.key_version, nonce = EXCLUDED.nonce, " +
                    "ciphertext = EXCLUDED.ciphertext, updated_at = EXCLUDED.updated_at",
            ).use { st ->
                st.setLong(1, accountId)
                st.setInt(2, sealed.keyVersion)
                st.setBytes(3, sealed.nonce)
                st.setBytes(4, sealed.ciphertext)
                st.setTimestamp(5, Timestamp(nowMs))
                st.setTimestamp(6, Timestamp(nowMs))
                st.executeUpdate()
            }
        }
    }

    fun get(accountId: Long): StoredSubscription? = dataSource.connection.use { c ->
        c.prepareStatement("SELECT key_version, nonce, ciphertext, updated_at FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs ->
                if (rs.next()) StoredSubscription(SealedCredentials(rs.getInt(1), rs.getBytes(2), rs.getBytes(3)), rs.getTimestamp(4).time) else null
            }
        }
    }

    fun delete(accountId: Long): Boolean = dataSource.connection.use { c ->
        c.prepareStatement("DELETE FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeUpdate() == 1
        }
    }
}
