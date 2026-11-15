@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.refresh

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/**
 * Invariants de [CatalogSync] sur des scénarios ALÉATOIRES en temps virtuel (graines fixes) : jamais deux sections en
 * même temps, âge maximal (ici 60 s) respecté pour chaque section entre un succès et la tentative suivante, état final
 * inactif, aucune tentative automatique après un échec (une demande = au plus un appel par section et par passage).
 */
class CatalogSyncInvariantsTest {

    private val base = FakeClock.DEFAULT_START_MS

    @Test
    fun `random foreground requests never overlap and always respect the 60 second debounce`() = runTest {
        var attempts = 0
        for (seed in 1..60) {
            val random = Random(seed)
            val clock = Clock { base + testScheduler.currentTime }
            var active = 0
            var maxActive = 0
            val lastSuccess = HashMap<ContentType, Long>()
            val violations = mutableListOf<String>()

            val refresher = SectionRefresher { type ->
                val start = clock.nowMs()
                attempts++
                active++
                maxActive = maxOf(maxActive, active)
                lastSuccess[type]?.let { if (start - it < 60_000) violations += "graine=$seed $type relancée ${start - it} ms après son succès" }
                try {
                    delay(random.nextLong(0, 6_000))
                    if (random.nextInt(100) < 25) throw IOException("échec simulé")
                    lastSuccess[type] = clock.nowMs()
                } finally {
                    active--
                }
            }
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val sync = CatalogSync(scope, refresher, clock, RefreshPolicy(maxAgeMs = 60_000))
                repeat(60) {
                    advanceTimeBy(random.nextLong(0, 30_000))
                    sync.request(RefreshReason.FOREGROUND)
                }
                advanceUntilIdle()

                assertTrue("graine=$seed : sections simultanées ($maxActive)", maxActive <= 1)
                assertTrue(violations.toString(), violations.isEmpty())
                assertFalse("graine=$seed : état final inactif", sync.state.value.inProgress)
                assertEquals("graine=$seed : dernière réussite", lastSuccess.values.maxOrNull(), sync.state.value.lastSuccessAtMs)
            } finally {
                scope.cancel()
            }
        }
        assertTrue("assez de tentatives exercées : $attempts", attempts > 500)
    }

    @Test
    fun `random forced and foreground requests never overlap and always end idle`() = runTest {
        for (seed in 100..160) {
            val random = Random(seed)
            val clock = Clock { base + testScheduler.currentTime }
            var active = 0
            var maxActive = 0
            val refresher = SectionRefresher {
                active++
                maxActive = maxOf(maxActive, active)
                try {
                    delay(random.nextLong(0, 4_000))
                    if (random.nextInt(100) < 30) throw IOException("échec simulé")
                } finally {
                    active--
                }
            }
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val sync = CatalogSync(scope, refresher, clock)
                repeat(50) {
                    advanceTimeBy(random.nextLong(0, 15_000))
                    val reason = RefreshReason.entries[random.nextInt(RefreshReason.entries.size)]
                    sync.request(reason)
                }
                advanceUntilIdle()

                assertTrue("graine=$seed : sections simultanées ($maxActive)", maxActive <= 1)
                assertFalse("graine=$seed : état final inactif", sync.state.value.inProgress)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `without any further request nothing runs again`() = runTest {
        val clock = Clock { base + testScheduler.currentTime }
        var calls = 0
        val refresher = SectionRefresher {
            calls++
            delay(500)
            throw IOException("échec simulé")
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val sync = CatalogSync(scope, refresher, clock)
            sync.request(RefreshReason.COLD_START)
            advanceUntilIdle()
            val afterPass = calls

            advanceTimeBy(7L * 24 * 3_600_000) // une semaine de temps virtuel sans nouvelle demande
            advanceUntilIdle()

            assertEquals("un appel par section, jamais de nouvelle tentative automatique", 3, afterPass)
            assertEquals(afterPass, calls)
        } finally {
            scope.cancel()
        }
    }
}
