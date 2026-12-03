package fr.swisaif.tayef.server.auth

import java.sql.Connection
import java.sql.ResultSet
import java.sql.Timestamp
import javax.sql.DataSource

enum class AccountStatus(val db: String) {
    PENDING("pending"), ACTIVE("active"), REFUSED("refused"), SUSPENDED("suspended");

    companion object {
        fun of(db: String): AccountStatus = entries.first { it.db == db }
    }
}

enum class AccountRole(val db: String) {
    USER("user"), ADMIN("admin");

    companion object {
        fun of(db: String): AccountRole = entries.first { it.db == db }
    }
}

/** Un compte tel qu'en base ; [passwordHash] ne quitte jamais le serveur. */
data class Account(
    val id: Long,
    val email: String,
    val passwordHash: String,
    val status: AccountStatus,
    val role: AccountRole,
    val createdAtMs: Long,
    val decidedAtMs: Long?,
)

/** Résultat d'une décision de l'administrateur. */
enum class Decision { DONE, NOT_FOUND, LAST_ADMIN }

/** Une page de la liste des comptes ; voir [AccountStore.list]. */
data class AccountPage(val items: List<Account>, val next: Long?)

/** Taille de page par défaut et maximale de la liste des comptes de l'administrateur (ticket #161). */
const val DEFAULT_PAGE_SIZE = 50
const val MAX_PAGE_SIZE = 200

/**
 * Comptes et sessions en base (ticket #157), uniquement par requêtes paramétrées. Les heures viennent de l'appelant
 * (horloge injectable). Une adresse déjà connue ne déclenche aucune erreur de la base (`ON CONFLICT DO NOTHING`) : le
 * message d'erreur de PostgreSQL contiendrait l'adresse.
 */
class AccountStore(private val dataSource: DataSource) {

    /** Demande de compte (en attente) ; faux si l'adresse est déjà connue (rien n'est changé). */
    fun request(email: String, emailKey: String, passwordHash: String, nowMs: Long): Boolean = dataSource.connection.use { c ->
        c.prepareStatement(
            "INSERT INTO account (email, email_key, password_hash, status, role, created_at) VALUES (?, ?, ?, 'pending', 'user', ?) " +
                "ON CONFLICT (email_key) DO NOTHING",
        ).use { st ->
            st.setString(1, email)
            st.setString(2, emailKey)
            st.setString(3, passwordHash)
            st.setTimestamp(4, Timestamp(nowMs))
            st.executeUpdate() == 1
        }
    }

    /** Premier administrateur (commande du serveur) : crée le compte actif, ou rend actif et administrateur un compte connu. */
    fun upsertAdmin(email: String, emailKey: String, passwordHash: String, nowMs: Long): Long = dataSource.connection.use { c ->
        c.prepareStatement(
            "INSERT INTO account (email, email_key, password_hash, status, role, created_at, decided_at) VALUES (?, ?, ?, 'active', 'admin', ?, ?) " +
                "ON CONFLICT (email_key) DO UPDATE SET password_hash = EXCLUDED.password_hash, status = 'active', role = 'admin', " +
                "decided_at = EXCLUDED.decided_at RETURNING id",
        ).use { st ->
            st.setString(1, email)
            st.setString(2, emailKey)
            st.setString(3, passwordHash)
            st.setTimestamp(4, Timestamp(nowMs))
            st.setTimestamp(5, Timestamp(nowMs))
            st.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
    }

    fun byEmailKey(emailKey: String): Account? = dataSource.connection.use { c ->
        c.prepareStatement("SELECT * FROM account WHERE email_key = ?").use { st ->
            st.setString(1, emailKey)
            st.executeQuery().use { rs -> if (rs.next()) rs.account() else null }
        }
    }

    fun byId(id: Long): Account? = dataSource.connection.use { c ->
        c.prepareStatement("SELECT * FROM account WHERE id = ?").use { st ->
            st.setLong(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.account() else null }
        }
    }

    /**
     * Une page de comptes, les plus anciens d'abord (ticket #161). [next] = identifiant du dernier compte de la page
     * **s'il en reste après**, à passer comme `after` pour obtenir la page suivante ; `null` sur la dernière page.
     */
    fun list(status: AccountStatus?, after: Long, limit: Int): AccountPage = dataSource.connection.use { c ->
        require(limit in 1..MAX_PAGE_SIZE) { "limite hors bornes" }
        require(after >= 0) { "curseur négatif" }
        val sql = "SELECT * FROM account WHERE id > ?" + (if (status == null) "" else " AND status = ?") + " ORDER BY id LIMIT ?"
        c.prepareStatement(sql).use { st ->
            var index = 1
            st.setLong(index++, after)
            status?.let { st.setString(index++, it.db) }
            // Une ligne de plus que demandé : sa seule présence dit qu'une page suivante existe.
            st.setInt(index, limit + 1)
            val rows = st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.account()) } }
            if (rows.size > limit) {
                val items = rows.take(limit)
                AccountPage(items, items.last().id)
            } else {
                AccountPage(rows, null)
            }
        }
    }

    /**
     * Passe le compte [id] à [status]. Le dernier administrateur actif ne peut pas perdre ce statut : les administrateurs
     * actifs sont verrouillés pendant la décision, deux décisions simultanées ne peuvent pas retirer le dernier.
     * Un compte qui n'est plus actif perd ses sessions dans la même transaction.
     */
    fun decide(id: Long, status: AccountStatus, nowMs: Long): Decision = dataSource.connection.use { c ->
        c.transaction {
            if (status != AccountStatus.ACTIVE && lockActiveAdmins(c) == listOf(id)) return@transaction Decision.LAST_ADMIN
            val updated = c.prepareStatement("UPDATE account SET status = ?, decided_at = ? WHERE id = ?").use { st ->
                st.setString(1, status.db)
                st.setTimestamp(2, Timestamp(nowMs))
                st.setLong(3, id)
                st.executeUpdate()
            }
            if (updated == 0) return@transaction Decision.NOT_FOUND
            if (status != AccountStatus.ACTIVE) {
                revokeAll(c, id, nowMs)
                revokeDevices(c, id, nowMs)
            }
            Decision.DONE
        }
    }

    fun createSession(tokenHash: ByteArray, accountId: Long, nowMs: Long, expiresAtMs: Long) {
        dataSource.connection.use { c ->
            c.prepareStatement("INSERT INTO session (token_hash, account_id, created_at, expires_at) VALUES (?, ?, ?, ?)").use { st ->
                st.setBytes(1, tokenHash)
                st.setLong(2, accountId)
                st.setTimestamp(3, Timestamp(nowMs))
                st.setTimestamp(4, Timestamp(expiresAtMs))
                st.executeUpdate()
            }
        }
    }

    /** Compte d'une session valide (non révoquée, non expirée) **et actif** ; sinon `null`. */
    fun sessionAccount(tokenHash: ByteArray, nowMs: Long): Account? = dataSource.connection.use { c ->
        c.prepareStatement(
            "SELECT a.* FROM session s JOIN account a ON a.id = s.account_id " +
                "WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > ? AND a.status = 'active'",
        ).use { st ->
            st.setBytes(1, tokenHash)
            st.setTimestamp(2, Timestamp(nowMs))
            st.executeQuery().use { rs -> if (rs.next()) rs.account() else null }
        }
    }

    fun revokeSession(tokenHash: ByteArray, nowMs: Long) {
        dataSource.connection.use { c ->
            c.prepareStatement("UPDATE session SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL").use { st ->
                st.setTimestamp(1, Timestamp(nowMs))
                st.setBytes(2, tokenHash)
                st.executeUpdate()
            }
        }
    }

    /** Coupe toutes les sessions du compte ; rend leur nombre. */
    /**
     * Supprime le compte [id] (#216) et, par les clés étrangères (`ON DELETE CASCADE`), tout ce qui lui est lié : sessions,
     * abonnement chiffré et copie du catalogue de sa source, box reliées et codes de liaison validés, reprise, favoris.
     * Même règle que [decide] : le dernier administrateur actif ne peut pas être supprimé (administrateurs actifs verrouillés).
     */
    fun delete(id: Long): Decision = dataSource.connection.use { c ->
        c.transaction {
            if (lockActiveAdmins(c) == listOf(id)) return@transaction Decision.LAST_ADMIN
            val deleted = c.prepareStatement("DELETE FROM account WHERE id = ?").use { st ->
                st.setLong(1, id)
                st.executeUpdate()
            }
            if (deleted == 0) Decision.NOT_FOUND else Decision.DONE
        }
    }

    /** Administrateurs actifs, verrouillés jusqu'à la fin de la transaction : deux décisions simultanées s'attendent. */
    private fun lockActiveAdmins(c: Connection): List<Long> =
        c.prepareStatement("SELECT id FROM account WHERE role = 'admin' AND status = 'active' FOR UPDATE").use { st ->
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getLong(1)) } }
        }

    fun revokeAll(accountId: Long, nowMs: Long): Int = dataSource.connection.use { c -> revokeAll(c, accountId, nowMs) }

    private fun revokeAll(c: Connection, accountId: Long, nowMs: Long): Int =
        c.prepareStatement("UPDATE session SET revoked_at = ? WHERE account_id = ? AND revoked_at IS NULL").use { st ->
            st.setTimestamp(1, Timestamp(nowMs))
            st.setLong(2, accountId)
            st.executeUpdate()
        }

    /** Coupe aussi les box connectées du compte (ticket #171), dans la même transaction que la décision. */
    private fun revokeDevices(c: Connection, accountId: Long, nowMs: Long): Int =
        c.prepareStatement("UPDATE device_token SET revoked_at = ? WHERE account_id = ? AND revoked_at IS NULL").use { st ->
            st.setTimestamp(1, Timestamp(nowMs))
            st.setLong(2, accountId)
            st.executeUpdate()
        }

    private fun ResultSet.account() = Account(
        id = getLong("id"),
        email = getString("email"),
        passwordHash = getString("password_hash"),
        status = AccountStatus.of(getString("status")),
        role = AccountRole.of(getString("role")),
        createdAtMs = getTimestamp("created_at").time,
        decidedAtMs = getTimestamp("decided_at")?.time,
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
}