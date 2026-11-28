package fr.swisaif.tayef.server

import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Démarrage : configuration de l'environnement, base (migrations comprises), puis le serveur HTTP.
 *
 * Commande `create-admin <e-mail>` (#157) : crée (ou rend actif et administrateur) le compte, avec un mot de passe lu sur
 * l'entrée standard, **jamais** dans les arguments (visibles dans la liste des processus) ni dans le journal.
 */
fun main(args: Array<String>) {
    val config = ServerConfig.fromEnvironment()
    val dataSource = Database.open(config.database)
    val clock = SystemWallClock
    val auth = AuthService(AccountStore(dataSource), PasswordHasher(), LoginThrottle(clock), clock)

    if (args.firstOrNull() == "create-admin") {
        val email = args.getOrNull(1) ?: run {
            System.err.println("Usage : create-admin <e-mail> (mot de passe sur l'entrée standard)")
            exitProcess(2)
        }
        val password = System.console()?.readPassword("Mot de passe (10 à 128 caractères) : ")?.let(::String)
            ?: BufferedReader(InputStreamReader(System.`in`)).readLine()
        val id = password?.let { auth.bootstrapAdmin(email, it) }
        dataSource.close()
        if (id == null) {
            System.err.println("Adresse ou mot de passe invalide : rien n'a été créé.")
            exitProcess(1)
        }
        println("Administrateur prêt (compte n° $id).")
        return
    }

    Runtime.getRuntime().addShutdownHook(Thread { dataSource.close() })
    embeddedServer(Netty, host = config.host, port = config.port) {
        tayefModule(dataSource, auth, config.publicOrigin)
    }.start(wait = true)
}
