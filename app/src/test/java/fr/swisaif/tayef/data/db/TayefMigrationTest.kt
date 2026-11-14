package fr.swisaif.tayef.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.ContentType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Migrations de la base du catalogue sur un vrai SQLite (Robolectric) avec les schémas exportés `app/schemas` : le schéma
 * obtenu doit être exactement celui de `2.json` (Room le valide), le catalogue existant est conservé, l'index plein texte
 * est rempli et ses déclencheurs fonctionnent. Données fictives uniquement.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TayefMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TayefDatabase::class.java)

    private fun createV1(name: String) {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO category (sourceId, type, id, name, parentId, position) VALUES ('src', 'MOVIE', '10', 'Action', NULL, 0)")
            execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation) " +
                    "VALUES ('src', 'MOVIE', '1', '10', 'Dune', 'dune', 'a.png', '8', 'mp4', NULL, 300, 0, 4)",
            )
            execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation) " +
                    "VALUES ('src', 'MOVIE', '2', '10', 'Les dunes de sable', 'les dunes de sable', NULL, NULL, 'mkv', NULL, NULL, 1, 4)",
            )
            execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation) " +
                    "VALUES ('src', 'LIVE', '7', '3', 'TF1 HD', 'tf1 hd', NULL, NULL, NULL, '7', NULL, 0, 2)",
            )
            execSQL("INSERT INTO sync_state (sourceId, type, generation, fetchedAtMs, itemCount) VALUES ('src', 'MOVIE', 4, 123456, 2)")
            close()
        }
    }

    @Test
    fun `1 to 2 keeps the whole catalogue, validates against the exported schema and fills the full text index`() {
        createV1("mig-test")

        val db = helper.runMigrationsAndValidate("mig-test", 2, true, *TayefMigrations.ALL)

        db.query("SELECT COUNT(*) FROM item").use { c ->
            c.moveToFirst()
            assertEquals("aucune ligne perdue", 3, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM category").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT fetchedAtMs, itemCount FROM sync_state WHERE sourceId = 'src' AND type = 'MOVIE'").use { c ->
            c.moveToFirst()
            assertEquals("état de synchronisation conservé", 123456L, c.getLong(0))
            assertEquals(2, c.getInt(1))
        }
        db.query("SELECT title, addedAt, generation, isPrimary, variantCount, variantKey FROM item WHERE id = '1' AND type = 'MOVIE'").use { c ->
            c.moveToFirst()
            assertEquals("Dune", c.getString(0))
            assertEquals(300L, c.getLong(1))
            assertEquals(4L, c.getLong(2))
            assertEquals("entrée principale par défaut", 1, c.getInt(3))
            assertEquals(1, c.getInt(4))
            assertTrue(c.isNull(5))
        }
        db.query("SELECT item.id FROM item JOIN item_fts ON item_fts.docid = item.rowid WHERE item_fts MATCH 'dune*' ORDER BY item.id").use { c ->
            val ids = ArrayList<String>()
            while (c.moveToNext()) ids += c.getString(0)
            assertEquals("le catalogue existant est déjà indexé", listOf("1", "2"), ids)
        }
    }

    @Test
    fun `after the migration the triggers keep the full text index in sync`() {
        createV1("mig-triggers")
        val db = helper.runMigrationsAndValidate("mig-triggers", 2, true, *TayefMigrations.ALL)

        db.execSQL(
            "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation, variantKey, isPrimary, variantCount) " +
                "VALUES ('src', 'MOVIE', '3', '10', 'Dune Part Two', 'dune part two', NULL, NULL, NULL, NULL, NULL, 2, 5, NULL, 1, 1)",
        )
        db.execSQL("UPDATE item SET normTitle = 'arrakis' WHERE id = '2' AND type = 'MOVIE'")
        db.execSQL("DELETE FROM item WHERE id = '1' AND type = 'MOVIE'")

        fun match(term: String): List<String> = db.query("SELECT item.id FROM item JOIN item_fts ON item_fts.docid = item.rowid WHERE item_fts MATCH '$term' ORDER BY item.id")
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        assertEquals("ajout indexé, suppression retirée de l'index", listOf("3"), match("dune*"))
        assertEquals("mise à jour réindexée", listOf("2"), match("arrakis*"))
        assertTrue("l'ancien texte n'est plus indexé", match("sable*").isEmpty())
    }

    @Test
    fun `the migrated database opens through Room, reads the old catalogue and accepts a new synchronisation`() = runBlocking<Unit> {
        createV1("mig-room")
        helper.runMigrationsAndValidate("mig-room", 2, true, *TayefMigrations.ALL).close()

        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.databaseBuilder(context, TayefDatabase::class.java, "mig-room").addMigrations(*TayefMigrations.ALL).allowMainThreadQueries().build()
        try {
            val store = RoomCatalogStore(db)
            assertEquals(listOf("1", "2"), store.query(CatalogQuery("src", ContentType.MOVIE, text = "dune"), 10, 0).map { it.id }.sorted())
            assertEquals(123456L, store.meta("src", ContentType.MOVIE)?.fetchedAtMs)

            // Une nouvelle actualisation (génération suivante) réécrit sans doublon et garde l'index cohérent.
            val writer = store.beginSync("src", ContentType.MOVIE)
            writer.putItems(
                listOf(
                    fr.swisaif.tayef.data.CatalogItem("1", "Dune", "a.png", ContentType.MOVIE, categoryId = "10"),
                    fr.swisaif.tayef.data.CatalogItem("9", "Dunkerque", null, ContentType.MOVIE, categoryId = "10"),
                ),
            )
            writer.commit(999L)

            assertEquals("l'élément retiré de la source disparaît de l'index", listOf("1"), store.query(CatalogQuery("src", ContentType.MOVIE, text = "dune"), 10, 0).map { it.id })
            assertEquals(listOf("9"), store.query(CatalogQuery("src", ContentType.MOVIE, text = "dunk"), 10, 0).map { it.id })
            assertEquals(2, store.count("src", ContentType.MOVIE, null))
        } finally {
            db.close()
        }
    }
}

