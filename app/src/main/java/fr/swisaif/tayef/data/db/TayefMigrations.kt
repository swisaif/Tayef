package fr.swisaif.tayef.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import fr.swisaif.tayef.domain.catalog.ContentLanguage

/**
 * Migrations de [TayefDatabase]. **Aucune n'est destructive** : le catalogue déjà en base est conservé et reste lisible
 * dès l'ouverture ; les données utilisateur (favoris, progression, préférences, source) ne sont pas dans cette base.
 * Chaque migration est testée sur un vrai SQLite (`TayefMigrationTest`, `MigrationTestHelper` et schémas exportés).
 */
object TayefMigrations {

    /**
     * 1 → 2 :
     * - colonnes de variantes LIVE (`variantKey`, `isPrimary`, `variantCount`) ; les lignes existantes valent « entrée
     *   principale, aucune variante » jusqu'à la prochaine actualisation, qui les calcule ;
     * - index d'ordre `(source, type, addedAt DESC, position)` et `(source, type, catégorie, addedAt DESC, position)` à
     *   la place de l'ancien index de catégorie, plus un index de variantes ;
     * - index plein texte FTS4 du titre normalisé (contenu externe), ses déclencheurs de synchronisation (identiques à
     *   ceux que Room génère pour une base neuve) et son remplissage depuis le catalogue existant.
     *
     * Le SQL reproduit exactement le schéma exporté `2.json` : Room le vérifie à l'ouverture.
     */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `item` ADD COLUMN `variantKey` TEXT")
            db.execSQL("ALTER TABLE `item` ADD COLUMN `isPrimary` INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE `item` ADD COLUMN `variantCount` INTEGER NOT NULL DEFAULT 1")

            db.execSQL("DROP INDEX IF EXISTS `index_item_sourceId_type_categoryId_addedAt`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_item_sourceId_type_addedAt_position` ON `item` " +
                    "(`sourceId` ASC, `type` ASC, `addedAt` DESC, `position` ASC)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_item_sourceId_type_categoryId_addedAt_position` ON `item` " +
                    "(`sourceId` ASC, `type` ASC, `categoryId` ASC, `addedAt` DESC, `position` ASC)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_sourceId_type_variantKey` ON `item` (`sourceId`, `type`, `variantKey`)")

            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `item_fts` USING FTS4(`normTitle` TEXT NOT NULL, tokenize=unicode61, content=`item`)")
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE BEFORE UPDATE ON `item` " +
                    "BEGIN DELETE FROM `item_fts` WHERE `docid`=OLD.`rowid`; END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_BEFORE_DELETE BEFORE DELETE ON `item` " +
                    "BEGIN DELETE FROM `item_fts` WHERE `docid`=OLD.`rowid`; END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE AFTER UPDATE ON `item` " +
                    "BEGIN INSERT INTO `item_fts`(`docid`, `normTitle`) VALUES (NEW.`rowid`, NEW.`normTitle`); END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_AFTER_INSERT AFTER INSERT ON `item` " +
                    "BEGIN INSERT INTO `item_fts`(`docid`, `normTitle`) VALUES (NEW.`rowid`, NEW.`normTitle`); END",
            )
            // Index du catalogue déjà en base : le plein texte est utilisable dès la première ouverture.
            db.execSQL("INSERT INTO `item_fts`(`docid`, `normTitle`) SELECT `rowid`, `normTitle` FROM `item`")
        }
    }

    /**
     * 2 → 3 (ticket #78) : note numérique `ratingScore` (colonne calculée à l'écriture) et deux index, pour que l'ordre de la
     * source (Live) et « Les mieux notés » ne trient plus toute la section à chaque page.
     *
     * Le remplissage reprend la règle de `CategoryCover.ratingScore` (virgule décimale, premier nombre, 0 si absente ou
     * négative). Les déclencheurs de mise à jour de l'index plein texte sont retirés le temps du remplissage puis recréés à
     * l'identique : le titre ne change pas, l'index n'a pas à être réécrit (mise à jour rapide sur la box). Le SQL reproduit
     * exactement le schéma exporté `3.json` : Room le vérifie à l'ouverture.
     */
    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `item` ADD COLUMN `ratingScore` REAL NOT NULL DEFAULT 0")

            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE")
            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE")
            db.execSQL(
                "UPDATE `item` SET `ratingScore` = MAX(COALESCE(CAST(REPLACE(`rating`, ',', '.') AS REAL), 0), 0) " +
                    "WHERE `rating` IS NOT NULL",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE BEFORE UPDATE ON `item` " +
                    "BEGIN DELETE FROM `item_fts` WHERE `docid`=OLD.`rowid`; END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE AFTER UPDATE ON `item` " +
                    "BEGIN INSERT INTO `item_fts`(`docid`, `normTitle`) VALUES (NEW.`rowid`, NEW.`normTitle`); END",
            )

            db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_sourceId_type_position` ON `item` (`sourceId`, `type`, `position`)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_item_sourceId_type_ratingScore_addedAt_position` ON `item` " +
                    "(`sourceId` ASC, `type` ASC, `ratingScore` DESC, `addedAt` DESC, `position` ASC)",
            )
        }
    }

    /**
     * 3 → 4 (ticket #108) : langue des films et des séries (`language`), reconnue par `ContentLanguage` d'après l'étiquette
     * en tête du titre. La règle n'existe qu'en Kotlin : le catalogue déjà en base est lu une fois et seules les lignes dont
     * la langue est reconnue sont mises à jour, par leur `rowid`. Les déclencheurs de mise à jour de l'index plein texte
     * sont retirés le temps du remplissage puis recréés à l'identique (le titre ne change pas). Le filtre des langues marche
     * donc dès l'ouverture, sans attendre la prochaine actualisation. Le SQL reproduit exactement le schéma `4.json`.
     */
    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `item` ADD COLUMN `language` TEXT")

            val found = ArrayList<Pair<Long, String>>()
            db.query("SELECT `rowid`, `title` FROM `item` WHERE `type` <> 'LIVE'").use { c ->
                while (c.moveToNext()) {
                    val language = if (c.isNull(1)) null else ContentLanguage.of(c.getString(1))
                    if (language != null) found += c.getLong(0) to language
                }
            }
            if (found.isEmpty()) return

            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE")
            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE")
            db.compileStatement("UPDATE `item` SET `language` = ? WHERE `rowid` = ?").use { update ->
                for ((rowId, language) in found) {
                    update.bindString(1, language)
                    update.bindLong(2, rowId)
                    update.executeUpdateDelete()
                    update.clearBindings()
                }
            }
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE BEFORE UPDATE ON `item` " +
                    "BEGIN DELETE FROM `item_fts` WHERE `docid`=OLD.`rowid`; END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE AFTER UPDATE ON `item` " +
                    "BEGIN INSERT INTO `item_fts`(`docid`, `normTitle`) VALUES (NEW.`rowid`, NEW.`normTitle`); END",
            )
        }
    }

    /**
     * 4 → 5 (performance) : les déclencheurs de mise à jour de l'index plein texte ne réécrivent plus une ligne dont le
     * **titre normalisé n'a pas changé** (voir [narrowFtsUpdateTriggers]). Aucune table ni colonne ne change : le schéma
     * exporté `5.json` est celui de `4.json`.
     */
    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            narrowFtsUpdateTriggers(db)
        }
    }

    /**
     * Version des règles des colonnes calculées enregistrée avec l'état de chaque section (ticket #132). Les sections
     * existantes prennent 0 (inconnue) : leur prochaine synchronisation recalcule tout une fois, sans rien effacer.
     */
    /**
     * Rattrapage annoncé et identifiant de guide des chaînes (ticket #87). Vides pour les lignes existantes : la
     * synchronisation suivante les remplit pour les chaînes qui les annoncent (la ligne a changé, elle est réécrite).
     */
    val MIGRATION_6_7: Migration = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE item ADD COLUMN archiveDays INTEGER")
            db.execSQL("ALTER TABLE item ADD COLUMN epgChannelId TEXT")
        }
    }

    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE sync_state ADD COLUMN rulesVersion INTEGER NOT NULL DEFAULT 0")
        }
    }

    /**
     * Remplace les déclencheurs de mise à jour que Room génère pour l'index plein texte (`item_fts`, contenu externe) par
     * les mêmes, limités à `WHEN OLD.normTitle IS NOT NEW.normTitle`. Ceux de Room réécrivent la ligne dans l'index à
     * **chaque** `UPDATE` de `item`, même si seul `variantCount`, `isPrimary`, `position` ou la note change : or une
     * actualisation met à jour ces colonnes pour une grande partie du catalogue (une chaîne ajoutée en tête de liste décale
     * la position de toutes les suivantes). Mesuré sur un catalogue synthétique : voir `CatalogPerfProbe2Test`.
     *
     * Les déclencheurs d'insertion et de suppression ne changent pas. Room ne vérifie pas les déclencheurs à l'ouverture
     * (seulement tables, colonnes et index) : appelée aussi à la création d'une base neuve ([TayefDatabase.open]).
     */
    fun narrowFtsUpdateTriggers(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE")
        db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE")
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_BEFORE_UPDATE BEFORE UPDATE ON `item` " +
                "WHEN OLD.`normTitle` IS NOT NEW.`normTitle` " +
                "BEGIN DELETE FROM `item_fts` WHERE `docid`=OLD.`rowid`; END",
        )
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_item_fts_AFTER_UPDATE AFTER UPDATE ON `item` " +
                "WHEN OLD.`normTitle` IS NOT NEW.`normTitle` " +
                "BEGIN INSERT INTO `item_fts`(`docid`, `normTitle`) VALUES (NEW.`rowid`, NEW.`normTitle`); END",
        )
    }

    /** Toutes les migrations, dans l'ordre ; aucune migration destructive de repli n'est configurée. */
    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
}

