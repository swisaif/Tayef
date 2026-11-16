package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ticket #87 : rattrapage seulement si le serveur l'annonce, avec une durée lisible ; jamais simulé. */
class CatchUpTest {

    @Test
    fun `an announced archive gives its days`() {
        assertEquals(7, CatchUp.archiveDays("1", "7"))
        assertEquals(3, CatchUp.archiveDays(" 1 ", " 3 "))
        assertEquals(2, CatchUp.archiveDays("true", "2"))
    }

    @Test
    fun `no announcement or no readable duration means no catch up`() {
        assertNull(CatchUp.archiveDays("0", "7"))
        assertNull(CatchUp.archiveDays(null, "7"))
        assertNull(CatchUp.archiveDays("", "7"))
        assertNull(CatchUp.archiveDays("1", null))
        assertNull(CatchUp.archiveDays("1", "0"))
        assertNull(CatchUp.archiveDays("1", "-2"))
        assertNull(CatchUp.archiveDays("1", "abc"))
    }
}
