package fr.swisaif.tayef.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Base locale Tayef (Room / SQLite, journal WAL) : catalogue (catégories, éléments, index plein texte FTS4) et état des
 * actualisations. Aucune donnée utilisateur (favoris, progression, préférences, source) : elles vivent dans leurs propres
 * stockages et ne sont jamais touchées par une migration ni une actualisation du catalogue.
 *
 * Versions : 1 = catalogue ; 2 = index d'ordre, variantes LIVE et plein texte FTS4 ([TayefMigrations.MIGRATION_1_2]) ;
 * 3 = note indexée (#78) ; 4 = langue des contenus (#108) ; 5 = déclencheurs FTS limités aux changements de titre.
 * Le schéma est exporté dans `app/schemas` ; toute évolution passe par une migration explicite et testée, jamais par une
 * migration destructive (`fallbackToDestructiveMigration` est volontairement absent).
 */
@Database(
    entities = [CategoryEntity::class, ItemEntity::class, ItemFtsEntity::class, SyncStateEntity::class],
    version = 7,
    exportSchema = true,
)
abstract class TayefDatabase : RoomDatabase() {

    abstract fun catalogDao(): CatalogDao

    companion object {
        const val FILE_NAME = "tayef.db"

        fun open(context: Context): TayefDatabase =
            Room.databaseBuilder(context.applicationContext, TayefDatabase::class.java, FILE_NAME)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(*TayefMigrations.ALL)
                // Ticket #61 : le journal WAL ne garde plus sur le disque la taille de la plus grosse synchronisation.
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // Base neuve : Room vient de créer les déclencheurs par défaut de l'index plein texte ; on les
                        // remplace par ceux qui ne réécrivent l'index que si le titre change (migration 4 → 5 pour l'existant).
                        TayefMigrations.narrowFtsUpdateTriggers(db)
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        runCatching { DatabaseMaintenance.applyPragmas(db) }
                    }
                })
                .build()
    }
}

