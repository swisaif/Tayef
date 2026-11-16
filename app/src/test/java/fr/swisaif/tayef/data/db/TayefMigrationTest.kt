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

    // ------------------------------------------------------------------ 2 → 3 (ticket #78)

    private fun createV2(name: String) {
        helper.createDatabase(name, 2).apply {
            fun movie(id: String, title: String, rating: String?) = execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation, variantKey, isPrimary, variantCount) " +
                    "VALUES ('src', 'MOVIE', '$id', '10', '$title', '${title.lowercase()}', NULL, ${rating?.let { "'$it'" } ?: "NULL"}, 'mp4', NULL, NULL, $id, 1, NULL, 1, 1)",
            )
            movie("1", "Dune", "7,5")
            movie("2", "Arrival", "8/10")
            movie("3", "Sans note", null)
            movie("4", "Texte", "bon")
            movie("5", "Negatif", "-2")
            execSQL("INSERT INTO item_fts(docid, normTitle) SELECT rowid, normTitle FROM item")
            close()
        }
    }

    @Test
    fun `2 to 3 fills the rating score with the display rule and validates against the exported schema`() {
        createV2("mig-23")

        val db = helper.runMigrationsAndValidate("mig-23", 3, true, *TayefMigrations.ALL)

        val scores = db.query("SELECT id, ratingScore FROM item ORDER BY id").use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getDouble(1)) }
        }
        assertEquals(mapOf("1" to 7.5, "2" to 8.0, "3" to 0.0, "4" to 0.0, "5" to 0.0), scores)
        for (id in listOf("1", "2", "3", "4", "5")) {
            assertEquals("même règle que l'affichage pour $id", fr.swisaif.tayef.domain.catalog.CategoryCover.ratingScore(
                db.query("SELECT rating FROM item WHERE id = '$id'").use { c -> c.moveToFirst(); if (c.isNull(0)) null else c.getString(0) },
            ), scores.getValue(id), 0.0)
        }
        val indexes = db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'item'").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        assertTrue(indexes.contains("index_item_sourceId_type_position"))
        assertTrue(indexes.contains("index_item_sourceId_type_ratingScore_addedAt_position"))
    }

    @Test
    fun `2 to 3 keeps the full text index and its update triggers`() {
        createV2("mig-23-fts")
        val db = helper.runMigrationsAndValidate("mig-23-fts", 3, true, *TayefMigrations.ALL)

        fun match(term: String): List<String> = db.query("SELECT item.id FROM item JOIN item_fts ON item_fts.docid = item.rowid WHERE item_fts MATCH '$term' ORDER BY item.id")
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        assertEquals("le remplissage n'a pas cassé l'index", listOf("1"), match("dune*"))
        db.execSQL("UPDATE item SET normTitle = 'arrakis' WHERE id = '1'")
        assertEquals("déclencheurs de mise à jour recréés", listOf("1"), match("arrakis*"))
        assertTrue(match("dune*").isEmpty())
    }

    // ------------------------------------------------------------------ 3 → 4 (ticket #108)

    private fun createV3(name: String) {
        helper.createDatabase(name, 3).apply {
            fun row(type: String, id: String, title: String) = execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation, variantKey, isPrimary, variantCount, ratingScore) " +
                    "VALUES ('src', '$type', '$id', '10', '$title', '${title.lowercase()}', NULL, NULL, 'mp4', NULL, NULL, $id, 1, NULL, 1, 1, 0)",
            )
            row("MOVIE", "1", "DE - Avatar")
            row("MOVIE", "2", "FR - Avatar")
            row("MOVIE", "3", "Avatar")
            row("SERIES", "4", "IT | Gomorra")
            row("SERIES", "5", "KH - Saiko")
            row("LIVE", "6", "DE - Das Erste")
            execSQL("INSERT INTO item_fts(docid, normTitle) SELECT rowid, normTitle FROM item")
            close()
        }
    }

    @Test
    fun `3 to 4 fills the language of movies and series from the title tag and validates against the exported schema`() {
        createV3("mig-34")

        val db = helper.runMigrationsAndValidate("mig-34", 4, true, *TayefMigrations.ALL)

        val languages = db.query("SELECT id, language FROM item ORDER BY id").use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), if (c.isNull(1)) null else c.getString(1)) }
        }
        assertEquals(
            "même règle que l'écriture ; pays (KH), titres sans étiquette et chaînes : langue inconnue",
            mapOf("1" to "de", "2" to "fr", "3" to null, "4" to "it", "5" to null, "6" to null),
            languages,
        )
    }

    @Test
    fun `3 to 4 keeps the full text index and its update triggers`() {
        createV3("mig-34-fts")
        val db = helper.runMigrationsAndValidate("mig-34-fts", 4, true, *TayefMigrations.ALL)

        fun match(term: String): List<String> = db.query("SELECT item.id FROM item JOIN item_fts ON item_fts.docid = item.rowid WHERE item_fts MATCH '$term' ORDER BY item.id")
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        assertEquals("le remplissage n'a pas cassé l'index", listOf("4"), match("gomorra*"))
        db.execSQL("UPDATE item SET normTitle = 'arrakis' WHERE id = '1'")
        assertEquals("déclencheurs de mise à jour recréés", listOf("1"), match("arrakis*"))
    }

    // ------------------------------------------------------------------ 4 → 5 (performance)

    private fun createV4(name: String) {
        helper.createDatabase(name, 4).apply {
            fun row(id: String, title: String) = execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation) " +
                    "VALUES ('src', 'MOVIE', '$id', '10', '$title', '${title.lowercase()}', NULL, NULL, 'mp4', NULL, NULL, $id, 1)",
            )
            row("1", "Dune")
            row("2", "Arrival")
            execSQL("INSERT INTO item_fts(docid, normTitle) SELECT rowid, normTitle FROM item")
            close()
        }
    }

    private fun updateTriggerSql(db: androidx.sqlite.db.SupportSQLiteDatabase): List<String> =
        db.query("SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name LIKE '%_UPDATE' ORDER BY name")
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    @Test
    fun `4 to 5 limits the full text update triggers to real title changes and keeps the index consistent`() {
        createV4("mig-45")
        val db = helper.runMigrationsAndValidate("mig-45", 5, true, *TayefMigrations.ALL)

        val triggers = updateTriggerSql(db)
        assertEquals("un déclencheur avant et un après la mise à jour", 2, triggers.size)
        assertTrue("limités au titre normalisé", triggers.all { it.contains("WHEN OLD.`normTitle` IS NOT NEW.`normTitle`") })

        fun match(term: String): List<String> = db.query("SELECT item.id FROM item JOIN item_fts ON item_fts.docid = item.rowid WHERE item_fts MATCH '$term' ORDER BY item.id")
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        // Une actualisation met à jour la position, le nombre de variantes, la génération… sans toucher au titre.
        db.execSQL("UPDATE item SET position = 9, variantCount = 3, isPrimary = 0, generation = 2 WHERE id = '1'")
        assertEquals("index intact, sans doublon", listOf("1"), match("dune*"))
        db.execSQL("INSERT INTO item_fts(item_fts) VALUES('integrity-check')") // lève si l'index diffère de la table

        // Un vrai changement de titre est toujours réindexé ; l'ancien texte n'est plus trouvé.
        db.execSQL("UPDATE item SET normTitle = 'arrakis', title = 'Arrakis' WHERE id = '1'")
        assertEquals(listOf("1"), match("arrakis*"))
        assertTrue(match("dune*").isEmpty())
        db.execSQL("INSERT INTO item_fts(item_fts) VALUES('integrity-check')")

        // Insertions et suppressions restent indexées.
        db.execSQL(
            "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation) " +
                "VALUES ('src', 'MOVIE', '3', '10', 'Dune 2', 'dune 2', NULL, NULL, 'mp4', NULL, NULL, 3, 2)",
        )
        db.execSQL("DELETE FROM item WHERE id = '2'")
        assertEquals(listOf("3"), match("dune*"))
        assertTrue(match("arrival*").isEmpty())
        db.execSQL("INSERT INTO item_fts(item_fts) VALUES('integrity-check')")
    }

    /** Empreinte du stockage de l'index plein texte FTS4 : répertoire de segments, segments (taille) et tailles de documents. */
    private fun ftsFingerprint(db: androidx.sqlite.db.SupportSQLiteDatabase): String =
        db.query(
            "SELECT (SELECT COUNT(*) FROM item_fts_segdir) || '/' || (SELECT COUNT(*) FROM item_fts_segments) || '/' || " +
                "(SELECT COALESCE(SUM(LENGTH(block)), 0) FROM item_fts_segments) || '/' || (SELECT COUNT(*) FROM item_fts_docsize) || '/' || " +
                "(SELECT COALESCE(SUM(LENGTH(size)), 0) FROM item_fts_docsize) || '/' || (SELECT COALESCE(SUM(LENGTH(root)), 0) FROM item_fts_segdir)",
        ).use { c ->
            c.moveToFirst()
            c.getString(0)
        }

    /**
     * Preuve **déterministe** (sans chronomètre) du gain de la migration : une actualisation met à jour la position, le
     * nombre de variantes, la génération… de la plupart des lignes sans toucher au titre ; ces `UPDATE` n'écrivent plus rien
     * dans l'index plein texte. Témoin : avec les déclencheurs par défaut de Room, la même mise à jour réécrit l'index.
     */
    @Test
    fun `an update that leaves the title alone writes nothing to the full text index, unlike Room's default triggers`() {
        createV4("mig-45-writes")
        val db = helper.runMigrationsAndValidate("mig-45-writes", 5, true, *TayefMigrations.ALL)

        val before = ftsFingerprint(db)
        db.execSQL("UPDATE item SET position = position + 5, variantCount = 3, isPrimary = 0, generation = 2")
        assertEquals("aucune écriture dans l'index plein texte", before, ftsFingerprint(db))

        // Témoin : les déclencheurs de mise à jour que Room génère (sans condition sur le titre).
        db.execSQL("DROP TRIGGER room_fts_content_sync_item_fts_BEFORE_UPDATE")
        db.execSQL("DROP TRIGGER room_fts_content_sync_item_fts_AFTER_UPDATE")
        db.execSQL(
            "CREATE TRIGGER room_fts_content_sync_item_fts_BEFORE_UPDATE BEFORE UPDATE ON `item` " +
                "BEGIN DELETE FROM `item_fts` WHERE `docid`=OLD.`rowid`; END",
        )
        db.execSQL(
            "CREATE TRIGGER room_fts_content_sync_item_fts_AFTER_UPDATE AFTER UPDATE ON `item` " +
                "BEGIN INSERT INTO `item_fts`(`docid`, `normTitle`) VALUES (NEW.`rowid`, NEW.`normTitle`); END",
        )
        db.execSQL("UPDATE item SET position = position + 5, generation = 3")
        assertTrue("avec les déclencheurs par défaut, l'index est réécrit", before != ftsFingerprint(db))
    }

    @Test
    fun `4 to 5 migration is idempotent on a database that already has the narrowed triggers`() {
        createV4("mig-45-twice")
        val db = helper.runMigrationsAndValidate("mig-45-twice", 5, true, *TayefMigrations.ALL)

        TayefMigrations.narrowFtsUpdateTriggers(db)

        assertEquals(2, updateTriggerSql(db).size)
    }

    // --------------------------------------------------- 5 → 6 (version des règles calculées, ticket #132)

    @Test
    fun `5 to 6 keeps the section states with an unknown rules version and validates against the exported schema`() {
        helper.createDatabase("mig-56", 5).apply {
            execSQL("INSERT INTO sync_state (sourceId, type, generation, fetchedAtMs, itemCount) VALUES ('src', 'MOVIE', 7, 123456, 2)")
            close()
        }
        val db = helper.runMigrationsAndValidate("mig-56", 6, true, *TayefMigrations.ALL)

        db.query("SELECT generation, fetchedAtMs, itemCount, rulesVersion FROM sync_state WHERE sourceId = 'src' AND type = 'MOVIE'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(7L, c.getLong(0))
            assertEquals(123456L, c.getLong(1))
            assertEquals(2, c.getInt(2))
            assertEquals("version inconnue : la prochaine synchronisation recalcule tout une fois", 0, c.getInt(3))
        }
        db.close()
    }

    // ------------------------------------------- 6 → 7 (rattrapage et guide des chaînes, ticket #87)

    @Test
    fun `6 to 7 adds empty catch up columns, keeps the rows and validates against the exported schema`() {
        helper.createDatabase("mig-67", 6).apply {
            execSQL(
                "INSERT INTO item (sourceId, type, id, categoryId, title, normTitle, image, rating, extension, num, addedAt, position, generation) " +
                    "VALUES ('src', 'LIVE', '1', '10', 'Chaîne fictive', 'chaine fictive', NULL, NULL, NULL, '1', NULL, 0, 1)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate("mig-67", 7, true, *TayefMigrations.ALL)

        db.query("SELECT title, archiveDays, epgChannelId FROM item WHERE id = '1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Chaîne fictive", c.getString(0))
            assertTrue("rattrapage inconnu jusqu'à la prochaine synchronisation", c.isNull(1))
            assertTrue(c.isNull(2))
        }
        db.close()
    }

    @Test
    fun `a new database opened by the application gets the narrowed triggers`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.deleteDatabase(TayefDatabase.FILE_NAME)
        val db = TayefDatabase.open(context)
        try {
            val triggers = updateTriggerSql(db.openHelper.writableDatabase)
            assertEquals(2, triggers.size)
            assertTrue(triggers.all { it.contains("WHEN OLD.`normTitle` IS NOT NEW.`normTitle`") })
        } finally {
            db.close()
            context.deleteDatabase(TayefDatabase.FILE_NAME)
        }
    }
}
