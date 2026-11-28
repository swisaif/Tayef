package fr.swisaif.tayef.server

import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.device.DeviceService
import fr.swisaif.tayef.server.device.DeviceStore
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.subscription.CredentialCipher
import fr.swisaif.tayef.server.subscription.SubscriptionService
import fr.swisaif.tayef.server.subscription.SubscriptionStore
import fr.swisaif.tayef.server.subscription.XtreamClient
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
        val code = createAdmin(
            auth,
            args.drop(1),
            readPassword = {
                System.console()?.readPassword("Mot de passe (10 à 128 caractères) : ")?.let(::String)
                    ?: BufferedReader(InputStreamReader(System.`in`)).readLine()
            },
            out = ::println,
            err = System.err::println,
        )
        dataSource.close()
        exitProcess(code)
    }

    val subscriptions = SubscriptionService(SubscriptionStore(dataSource), CredentialCipher(config.credentialKey), XtreamClient(GuardedClient()), clock)
    // Connexion de la box par code (#171) : essais de validation limités par compte, séparément des connexions.
    val devices = DeviceService(DeviceStore(dataSource), clock, approvals = LoginThrottle(clock))
    Runtime.getRuntime().addShutdownHook(Thread { dataSource.close() })
    embeddedServer(Netty, host = config.host, port = config.port) {
        tayefModule(dataSource, auth, config.publicOrigin, subscriptions, devices)
    }.start(wait = true)
}

/**
 * Commande `create-admin <e-mail>` : mot de passe lu par [readPassword] (console ou entrée standard), jamais affiché.
 * Rend le code de sortie : 0 fait, 1 adresse ou mot de passe invalide, 2 usage.
 */
fun createAdmin(auth: AuthService, args: List<String>, readPassword: () -> String?, out: (String) -> Unit, err: (String) -> Unit): Int {
    val email = args.singleOrNull() ?: run {
        err("Usage : create-admin <e-mail> (mot de passe sur l'entrée standard)")
        return 2
    }
    val id = readPassword()?.let { auth.bootstrapAdmin(email, it) } ?: run {
        err("Adresse ou mot de passe invalide : rien n'a été créé.")
        return 1
    }
    out("Administrateur prêt (compte n° $id).")
    return 0
}
