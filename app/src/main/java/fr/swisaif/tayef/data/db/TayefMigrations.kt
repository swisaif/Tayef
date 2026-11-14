package fr.swisaif.tayef.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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

    /** Toutes les migrations, dans l'ordre ; aucune migration destructive de repli n'est configurée. */
    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)
}

