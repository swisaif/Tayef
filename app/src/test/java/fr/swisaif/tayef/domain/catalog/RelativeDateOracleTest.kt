package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.TimeZone
import kotlin.random.Random

/**
 * Vérification différentielle de [RelativeDate] contre un ORACLE INDÉPENDANT (`java.time` : différence de jours
 * calendaires locaux), sur des dizaines de milliers de cas tirés avec une graine fixe, dont des cas concentrés autour
 * de CHAQUE changement d'heure de plusieurs fuseaux (été/hiver, décalages de 30 min, UTC+14, UTC−3:30).
 */
class RelativeDateOracleTest {

    private val day = 86_400_000L
    private val zoneIds = listOf(
        "UTC", "Europe/Paris", "America/New_York", "Asia/Kolkata", "Pacific/Auckland",
        "Australia/Lord_Howe", "Pacific/Kiritimati", "America/St_Johns",
    )

    private fun expected(added: Long, now: Long, zone: ZoneId): RelativeAdded {
        val addedDay = Instant.ofEpochMilli(added).atZone(zone).toLocalDate()
        val nowDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(addedDay, nowDay)
        return when {
            days <= 0 -> RelativeAdded.Today
            days == 1L -> RelativeAdded.Yesterday
            days <= RelativeDate.MAX_RELATIVE_DAYS -> RelativeAdded.DaysAgo(days.toInt())
            else -> RelativeAdded.OnDate(added)
        }
    }

    private fun check(added: Long, now: Long, zoneId: String) {
        val actual = RelativeDate.of(added, now, TimeZone.getTimeZone(zoneId))
        assertEquals("zone=$zoneId now=$now added=$added", expected(added, now, ZoneId.of(zoneId)), actual)
    }

    @Test
    fun `random instants over eleven years match the java time oracle`() {
        val random = Random(20_261_113)
        val from = ZonedDateTime.of(2020, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val until = ZonedDateTime.of(2031, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        repeat(30_000) {
            val zoneId = zoneIds.random(random)
            val now = random.nextLong(from, until)
            val added = now + random.nextLong(-120 * day, 5 * day) // jusqu'à 120 jours avant, 5 jours après
            check(added, now, zoneId)
        }
    }

    @Test
    fun `instants around every daylight saving transition match the java time oracle`() {
        val random = Random(20_261_114)
        val from = Instant.parse("2020-01-01T00:00:00Z")
        val until = Instant.parse("2031-01-01T00:00:00Z")
        var transitionsChecked = 0
        for (zoneId in zoneIds) {
            val rules = ZoneId.of(zoneId).rules
            var cursor = from
            while (true) {
                val transition = rules.nextTransition(cursor) ?: break
                if (transition.instant.isAfter(until)) break
                transitionsChecked++
                val center = transition.instant.toEpochMilli()
                repeat(80) {
                    val now = center + random.nextLong(-3 * day, 3 * day)
                    val added = now - random.nextLong(0, 40 * day)
                    check(added, now, zoneId)
                }
                cursor = transition.instant
            }
        }
        assertTrue("assez de changements d'heure couverts : $transitionsChecked", transitionsChecked > 100)
    }

    @Test
    fun `the exact 30 and 31 day boundary matches the oracle in every zone around transitions`() {
        for (zoneId in zoneIds) {
            val zone = ZoneId.of(zoneId)
            for (year in 2022..2028) {
                // « now » à midi local le 15 mars et le 15 novembre ; ajout 30 puis 31 jours calendaires plus tôt.
                for (month in listOf(3, 11)) {
                    val now = ZonedDateTime.of(year, month, 15, 12, 0, 0, 0, zone)
                    for (daysBack in listOf(29L, 30L, 31L)) {
                        val added = now.minusDays(daysBack).toInstant().toEpochMilli()
                        check(added, now.toInstant().toEpochMilli(), zoneId)
                    }
                }
            }
        }
    }
}
