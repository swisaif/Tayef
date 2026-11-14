@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.awaitCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Écriture asynchrone de la progression : ordonnée, regroupée (le dernier enregistrement d'une clé l'emporte dans
 * un lot) et exécutée dans la portée fournie, jamais dans l'appelant.
 */
class ProgressWriterTest {

    /** Dépôt factice : mémorise chaque lot reçu et le thread qui l'a exécuté. */
    private class RecordingRepository : ProgressRepository {
        val batches = CopyOnWriteArrayList<List<ProgressRecord>>()
        val threads = CopyOnWriteArrayList<String>()

        @Volatile
        var failuresLeft = 0

        override fun observe(sourceId: String): Flow<Map<ProgressKey, ProgressRecord>> = emptyFlow()

        override suspend fun get(key: ProgressKey): ProgressRecord? = null

        override suspend fun upsertAll(records: Collection<ProgressRecord>) {
            threads += Thread.currentThread().name
            if (failuresLeft > 0) {
                failuresLeft--
                throw IOException("disque plein (simulé)")
            }
            batches += records.toList()
        }

        override suspend fun remove(key: ProgressKey) = Unit

        override suspend fun clear(sourceId: String) = Unit

        override suspend fun clearAll() = Unit
    }

    private fun rec(
        id: String,
        position: Long = 40_000,
        source: String = Fixtures.SOURCE_A,
        type: ProgressType = ProgressType.MOVIE,
    ) = Fixtures.progressRecord(contentId = id, positionMs = position, sourceId = source, type = type)

    private fun positions(batch: List<ProgressRecord>) = batch.map { it.contentId to it.positionMs }

    @Test
    fun `write returns at once and the repository is only called by the provided scope`() = runTest {
        val repository = RecordingRepository()
        val writer = ProgressWriter(repository, backgroundScope)

        writer.write(rec("m1"))

        assertTrue("aucun appel au dépôt dans le thread appelant", repository.batches.isEmpty())
        runCurrent()
        assertEquals(1, repository.batches.size)
        assertEquals(rec("m1"), repository.batches.single().single())
    }

    @Test
    fun `records queued together form one batch and the last record of each key wins`() = runTest {
        val repository = RecordingRepository()
        val writer = ProgressWriter(repository, backgroundScope)

        writer.write(rec("m1", position = 10_000))
        writer.write(rec("m2", position = 20_000))
        writer.write(rec("m1", position = 30_000))
        writer.write(rec("m1", position = 50_000))
        runCurrent()

        val batch = repository.batches.single()
        assertEquals(listOf("m1" to 50_000L, "m2" to 20_000L), positions(batch))
    }

    @Test
    fun `same content id in different sources or types are never merged inside a batch`() = runTest {
        val repository = RecordingRepository()
        val writer = ProgressWriter(repository, backgroundScope)

        writer.write(rec("100", position = 1_000, source = Fixtures.SOURCE_A, type = ProgressType.MOVIE))
        writer.write(rec("100", position = 2_000, source = Fixtures.SOURCE_B, type = ProgressType.MOVIE))
        writer.write(rec("100", position = 3_000, source = Fixtures.SOURCE_A, type = ProgressType.EPISODE))
        runCurrent()

        val batch = repository.batches.single()
        assertEquals(3, batch.size)
        assertEquals(setOf(1_000L, 2_000L, 3_000L), batch.map { it.positionMs }.toSet())
    }

    @Test
    fun `writes separated in time are executed in order, one batch each`() = runTest {
        val repository = RecordingRepository()
        val writer = ProgressWriter(repository, backgroundScope)

        writer.write(rec("m1", position = 10_000))
        runCurrent()
        writer.write(rec("m1", position = 20_000))
        runCurrent()
        writer.write(rec("m2", position = 30_000))
        runCurrent()

        assertEquals(
            listOf(listOf("m1" to 10_000L), listOf("m1" to 20_000L), listOf("m2" to 30_000L)),
            repository.batches.map { positions(it) },
        )
    }

    @Test
    fun `batches preserve the order in which keys were first written`() = runTest {
        val repository = RecordingRepository()
        val writer = ProgressWriter(repository, backgroundScope)

        listOf("c", "a", "b").forEachIndexed { index, id -> writer.write(rec(id, position = (index + 1) * 1_000L)) }
        runCurrent()

        assertEquals(listOf("c", "a", "b"), repository.batches.single().map { it.contentId })
    }

    @Test
    fun `a large burst is delivered completely without loss`() = runTest {
        val repository = RecordingRepository()
        val writer = ProgressWriter(repository, backgroundScope)

        repeat(1_000) { writer.write(rec("m$it", position = 1_000L + it)) }
        runCurrent()

        val delivered = repository.batches.flatten()
        assertEquals(1_000, delivered.size)
        assertEquals((0 until 1_000).map { "m$it" }, delivered.map { it.contentId })
    }

    @Test
    fun `a failing write is swallowed and later writes still happen`() = runTest {
        val repository = RecordingRepository()
        repository.failuresLeft = 1
        val writer = ProgressWriter(repository, backgroundScope)

        writer.write(rec("m1", position = 10_000))
        runCurrent() // échec simulé, absorbé
        assertTrue(repository.batches.isEmpty())

        writer.write(rec("m2", position = 20_000))
        runCurrent()
        assertEquals(listOf(listOf("m2" to 20_000L)), repository.batches.map { positions(it) })
    }

    @Test
    fun `cancelling the provided scope stops the writer`() = runTest {
        val repository = RecordingRepository()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val writer = ProgressWriter(repository, scope)

        writer.write(rec("m1"))
        runCurrent()
        assertEquals(1, repository.batches.size)

        scope.cancel()
        writer.write(rec("m2"))
        advanceUntilIdle()
        assertEquals("l'écriture dépend de la portée fournie", 1, repository.batches.size)
    }

    @Test
    fun `writes run on the thread of the provided scope, not on the caller`() = runBlocking<Unit> {
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "progress-writer-fixture") }
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        try {
            val repository = RecordingRepository()
            val writer = ProgressWriter(repository, scope)

            writer.write(rec("m1"))
            awaitCondition("lot écrit par la portée fournie") { repository.batches.isNotEmpty() }

            // En mode débogage des coroutines, le nom du thread est suffixé (« … @coroutine#N ») : on compare le préfixe.
            val writerThread = repository.threads.single()
            val callerThread = Thread.currentThread().name.substringBefore(" @coroutine")
            assertTrue("thread de la portée fournie : $writerThread", writerThread.startsWith("progress-writer-fixture"))
            assertFalse("pas le thread appelant ($callerThread)", writerThread.startsWith(callerThread))
        } finally {
            scope.cancel()
            executor.shutdownNow()
        }
    }
}
