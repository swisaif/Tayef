package fr.swisaif.tayef.server

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

/**
 * Vraie base PostgreSQL pour les tests (ticket #155), démarrée par les tests eux-mêmes : ni Docker ni installation, sur
 * Linux comme sur Windows, et aussi quand les tests tournent en root (session cloud). Si elle ne démarre pas, les tests
 * **échouent** : ils ne sont jamais ignorés.
 */
object TestDatabase {

    private val postgres: EmbeddedPostgres by lazy {
        EmbeddedPostgres.start().also { pg -> Runtime.getRuntime().addShutdownHook(Thread { pg.close() }) }
    }
    private val counter = AtomicInteger()

    /** Une base vide, propre au test appelant : nom et accès. */
    fun fresh(): Pair<String, DataSource> {
        val name = "tayef_test_${counter.incrementAndGet()}"
        postgres.postgresDatabase.connection.use { it.createStatement().execute("CREATE DATABASE $name") }
        return name to postgres.getDatabase("postgres", name)
    }

    /** Accès à la base [name] comme le serveur le lit dans son environnement. */
    fun config(name: String): DatabaseConfig = DatabaseConfig(postgres.getJdbcUrl("postgres", name), "postgres", "postgres")
}
