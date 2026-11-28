package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.server.Database
import fr.swisaif.tayef.server.TestDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Ticket #170 : le curseur ne « saute » jamais une écriture. Les envois d'un même compte passent l'un après l'autre : un
 * numéro de séquence n'est attribué qu'une fois l'envoi précédent du compte validé, donc une lecture ne peut pas voir un
 * numéro plus grand que celui d'une écriture encore en cours.
 */
class SyncStoreTest {

    private fun record(id: String) = ProgressRecord("source", ProgressType.MOVIE, id, positionMs = 1_000, updatedAt = 1)

    @Test
    fun `a progress send waits for the send of the same account already in progress`() =
        waitsForTheSendInProgress({ store, id -> store.putProgress(id, "source", listOf(record("42"))).accepted }) { store, id ->
            store.progressAfter(id, "source", 0, 10).items.map { it.contentId }
        }

    @Test
    fun `a favorites send waits for the send of the same account already in progress`() =
        waitsForTheSendInProgress({ store, id -> store.putFavorites(id, "source", listOf(FavoriteChange(ContentType.MOVIE, "42", "Film", updatedAt = 1))).accepted }) { store, id ->
            store.favoritesAfter(id, "source", 0, 10).items.map { it.id }
        }

    private fun waitsForTheSendInProgress(send: (SyncStore, Long) -> Int, read: (SyncStore, Long) -> List<String>) {
        val (_, dataSource) = TestDatabase.fresh()
        Database.migrate(dataSource)
        val accountId = dataSource.connection.use { c ->
            c.createStatement().use { st ->
                st.executeQuery(
                    "INSERT INTO account (email, email_key, password_hash, status, role, created_at) " +
                        "VALUES ('ami@example.invalid', 'ami@example.invalid', 'x', 'active', 'user', now()) RETURNING id",
                ).use { rs -> rs.next(); rs.getLong(1) }
            }
        }
        val store = SyncStore(dataSource)

        // Un premier envoi du compte est « en cours » : sa transaction tient le compte.
        val inProgress = dataSource.connection
        inProgress.autoCommit = false
        inProgress.prepareStatement("SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { }
        }

        val second = CompletableFuture.supplyAsync { send(store, accountId) }
        val waited = try {
            second.get(1, TimeUnit.SECONDS)
            false
        } catch (e: TimeoutException) {
            true
        }
        assertTrue("le second envoi doit attendre la fin du premier", waited)
        assertTrue(read(store, accountId).isEmpty())

        inProgress.commit()
        inProgress.close()
        assertEquals(1, second.get(10, TimeUnit.SECONDS))
        assertEquals(listOf("42"), read(store, accountId))
    }
}
