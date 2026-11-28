package fr.swisaif.tayef.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

/** Démarrage : configuration de l'environnement, base (migrations comprises), puis le serveur HTTP. */
fun main() {
    val config = ServerConfig.fromEnvironment()
    val dataSource = Database.open(config.database)
    Runtime.getRuntime().addShutdownHook(Thread { dataSource.close() })
    embeddedServer(Netty, host = config.host, port = config.port) {
        tayefModule(dataSource)
    }.start(wait = true)
}
