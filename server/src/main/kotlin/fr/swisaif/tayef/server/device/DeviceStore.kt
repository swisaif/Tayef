package fr.swisaif.tayef.server.device

import java.sql.Connection
import java.sql.Timestamp
import javax.sql.DataSource

/** Une box connectée, vue du compte qui l'a validée. */
data class DeviceRow(val id: Long, val name: String, val createdAtMs: Long, val lastUsedAtMs: Long?)

/** Compte et appareil d'un jeton de box valide (jeton non révoqué, compte actif). */
data class DeviceSession(val deviceId: Long, val accountId: Long, val email: String, val deviceName: String)

/** Réponse à un sondage de la box. */
sealed interface PollOutcome {
    /** Le code n'est pas encore validé : la box continue de sonder. */
    data object Pending : PollOutcome
    /** Sondage trop rapproché du précédent : attendre l'intervalle annoncé. */
    data object SlowDown : PollOutcome
    /** Code inconnu, expiré ou déjà consommé : recommencer avec un nouveau code. */
    data object Expired : PollOutcome
    /** Le compte qui a validé le code n'est plus actif : aucun jeton n'est créé. */
    data object Denied : PollOutcome
    /** Jeton créé (seule son empreinte est en base) ; le code est consommé. */
    data object Granted : PollOutcome
}

/**
 * Codes de connexion et jetons des box en base (ticket #171), uniquement par requêtes paramétrées. Les codes et les
 * jetons n'arrivent ici que sous forme d'**empreintes** : rien de secret n'est stocké ni journalisé. Les heures viennent
 * de l'appelant (horloge injectable).
 */
class DeviceStore(private val dataSource: DataSource) {

    /** Supprime les codes expirés avant [beforeMs] (borne la taille de la table). */
    fun purgeExpired(beforeMs: Long): Int = dataSource.connection.use { c ->
        c.prepareStatement("DELETE FROM device_code WHERE expires_at < ?").use { st ->
            st.setTimestamp(1, Timestamp(beforeMs))
            st.executeUpdate()
        }
    }

    /** Codes encore valables et non consommés. */
    fun pendingCount(nowMs: Long): Int = dataSource.connection.use { c ->
        c.prepareStatement("SELECT count(*) FROM device_code WHERE expires_at > ? AND used = FALSE").use { st ->
            st.setTimestamp(1, Timestamp(nowMs))
            st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }
    }

    /** Enregistre un code ; faux si une empreinte existe déjà (collision, extrêmement rare : l'appelant en tire un autre). */
    fun createCode(deviceCodeHash: ByteArray, userCodeHash: ByteArray, name: String, nowMs: Long, expiresAtMs: Long): Boolean =
        dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO device_code (device_code_hash, user_code_hash, device_name, created_at, expires_at) " +
                    "VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
            ).use { st ->
                st.setBytes(1, deviceCodeHash)
                st.setBytes(2, userCodeHash)
                st.setString(3, name)
                st.setTimestamp(4, Timestamp(nowMs))
                st.setTimestamp(5, Timestamp(expiresAtMs))
                st.executeUpdate() == 1
            }
        }

    /**
     * Associe le code affiché [userCodeHash] au compte [accountId] ; rend le nom de l'appareil, ou `null` si le code est
     * inconnu, expiré, déjà validé ou déjà consommé (aucune de ces causes n'est distinguée).
     */
    fun approve(userCodeHash: ByteArray, accountId: Long, nowMs: Long): String? = dataSource.connection.use { c ->
        c.prepareStatement(
            "UPDATE device_code SET approved_account_id = ? " +
                "WHERE user_code_hash = ? AND expires_at > ? AND used = FALSE AND approved_account_id IS NULL RETURNING device_name",
        ).use { st ->
            st.setLong(1, accountId)
            st.setBytes(2, userCodeHash)
            st.setTimestamp(3, Timestamp(nowMs))
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    /**
     * Sondage de la box. La ligne du code est verrouillée pendant la décision : deux sondages simultanés ne peuvent pas
     * obtenir deux jetons. Quand le code est validé par un compte actif, [tokenHash] devient le jeton de la box et le code
     * est consommé dans la même transaction.
     */
    fun poll(deviceCodeHash: ByteArray, tokenHash: ByteArray, nowMs: Long, intervalMs: Long): PollOutcome = dataSource.connection.use { c ->
        c.transaction {
            val row = c.prepareStatement(
                "SELECT id, expires_at, last_polled_at, approved_account_id, used, device_name " +
                    "FROM device_code WHERE device_code_hash = ? FOR UPDATE",
            ).use { st ->
                st.setBytes(1, deviceCodeHash)
                st.executeQuery().use { rs ->
                    if (rs.next()) {
                        CodeRow(
                            id = rs.getLong("id"),
                            expiresAtMs = rs.getTimestamp("expires_at").time,
                            lastPolledAtMs = rs.getTimestamp("last_polled_at")?.time,
                            approvedAccountId = rs.getLong("approved_account_id").takeUnless { rs.wasNull() },
                            used = rs.getBoolean("used"),
                            deviceName = rs.getString("device_name"),
                        )
                    } else {
                        null
                    }
                }
            }
            if (row == null || row.used || row.expiresAtMs <= nowMs) return@transaction PollOutcome.Expired

            c.prepareStatement("UPDATE device_code SET last_polled_at = ? WHERE id = ?").use { st ->
                st.setTimestamp(1, Timestamp(nowMs))
                st.setLong(2, row.id)
                st.executeUpdate()
            }
            if (row.lastPolledAtMs != null && nowMs - row.lastPolledAtMs < intervalMs) return@transaction PollOutcome.SlowDown
            val accountId = row.approvedAccountId ?: return@transaction PollOutcome.Pending

            val active = c.prepareStatement("SELECT 1 FROM account WHERE id = ? AND status = 'active'").use { st ->
                st.setLong(1, accountId)
                st.executeQuery().use { rs -> rs.next() }
            }
            c.prepareStatement("UPDATE device_code SET used = TRUE WHERE id = ?").use { st ->
                st.setLong(1, row.id)
                st.executeUpdate()
            }
            if (!active) return@transaction PollOutcome.Denied

            c.prepareStatement("INSERT INTO device_token (token_hash, account_id, device_name, created_at) VALUES (?, ?, ?, ?)").use { st ->
                st.setBytes(1, tokenHash)
                st.setLong(2, accountId)
                st.setString(3, row.deviceName)
                st.setTimestamp(4, Timestamp(nowMs))
                st.executeUpdate()
            }
            PollOutcome.Granted
        }
    }

    /**
     * Compte et appareil du jeton [tokenHash] : jeton non révoqué **et compte actif**, sinon `null`. La date de dernier
     * usage n'est réécrite qu'une fois par [LAST_USED_GRANULARITY_MS] (pas une écriture par requête).
     */
    fun session(tokenHash: ByteArray, nowMs: Long): DeviceSession? = dataSource.connection.use { c ->
        val found = c.prepareStatement(
            "SELECT t.id, a.id, a.email, t.device_name, t.last_used_at FROM device_token t JOIN account a ON a.id = t.account_id " +
                "WHERE t.token_hash = ? AND t.revoked_at IS NULL AND a.status = 'active'",
        ).use { st ->
            st.setBytes(1, tokenHash)
            st.executeQuery().use { rs ->
                if (rs.next()) {
                    DeviceSession(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)) to rs.getTimestamp(5)?.time
                } else {
                    null
                }
            }
        } ?: return@use null
        val (session, lastUsedMs) = found
        if (lastUsedMs == null || nowMs - lastUsedMs >= LAST_USED_GRANULARITY_MS) {
            c.prepareStatement("UPDATE device_token SET last_used_at = ? WHERE id = ?").use { st ->
                st.setTimestamp(1, Timestamp(nowMs))
                st.setLong(2, session.deviceId)
                st.executeUpdate()
            }
        }
        session
    }

    /** Box connectées au compte, les plus anciennes d'abord (jamais le jeton ni son empreinte). */
    fun devices(accountId: Long): List<DeviceRow> = dataSource.connection.use { c ->
        c.prepareStatement(
            "SELECT id, device_name, created_at, last_used_at FROM device_token WHERE account_id = ? AND revoked_at IS NULL ORDER BY id",
        ).use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs ->
                buildList { while (rs.next()) add(DeviceRow(rs.getLong(1), rs.getString(2), rs.getTimestamp(3).time, rs.getTimestamp(4)?.time)) }
            }
        }
    }

    /** Révoque la box [deviceId] **du compte** [accountId] ; faux si elle n'existe pas, est déjà révoquée ou est à un autre compte. */
    fun revoke(accountId: Long, deviceId: Long, nowMs: Long): Boolean = dataSource.connection.use { c ->
        c.prepareStatement("UPDATE device_token SET revoked_at = ? WHERE id = ? AND account_id = ? AND revoked_at IS NULL").use { st ->
            st.setTimestamp(1, Timestamp(nowMs))
            st.setLong(2, deviceId)
            st.setLong(3, accountId)
            st.executeUpdate() == 1
        }
    }

    private class CodeRow(
        val id: Long,
        val expiresAtMs: Long,
        val lastPolledAtMs: Long?,
        val approvedAccountId: Long?,
        val used: Boolean,
        val deviceName: String,
    )

    private fun <T> Connection.transaction(block: () -> T): T {
        val previous = autoCommit
        autoCommit = false
        try {
            return block().also { commit() }
        } catch (e: Throwable) {
            rollback()
            throw e
        } finally {
            autoCommit = previous
        }
    }

    companion object {
        private const val LAST_USED_GRANULARITY_MS = 60_000L
    }
}

