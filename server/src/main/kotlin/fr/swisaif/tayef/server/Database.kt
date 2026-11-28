package fr.swisaif.tayef.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import javax.sql.DataSource

/**
 * Seul point d'accès à la base PostgreSQL (ticket #155) : un pool de connexions, et les migrations numérotées de
 * `src/main/resources/db/migration` appliquées au démarrage, dans l'ordre. Une migration fusionnée n'est jamais modifiée :
 * on en ajoute une nouvelle.
 */
object Database {

    const val MIGRATIONS = "classpath:db/migration"

    fun open(config: DatabaseConfig, maxConnections: Int = 10): HikariDataSource {
        val pool = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = config.url
                username = config.user
                password = config.password
                maximumPoolSize = maxConnections
                poolName = "tayef"
            },
        )
        try {
            migrate(pool)
        } catch (e: Exception) {
            pool.close()
            throw e
        }
        return pool
    }

    /** Applique les migrations en attente ; rend leur nombre. */
    fun migrate(dataSource: DataSource): Int =
        Flyway.configure()
            .dataSource(dataSource)
            .locations(MIGRATIONS)
            .load()
            .migrate()
            .migrationsExecuted
}
