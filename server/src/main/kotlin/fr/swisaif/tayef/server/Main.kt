package fr.swisaif.tayef.server

import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.ClientGuard
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.catalog.BrowseService
import fr.swisaif.tayef.server.catalog.BrowseStore
import fr.swisaif.tayef.server.catalog.CatalogStore
import fr.swisaif.tayef.server.catalog.CatalogSync
import fr.swisaif.tayef.server.catalog.SearchService
import fr.swisaif.tayef.server.catalog.VariantsService
import fr.swisaif.tayef.server.device.DeviceService
import fr.swisaif.tayef.server.device.DeviceStore
import fr.swisaif.tayef.server.images.ImageCache
import fr.swisaif.tayef.server.images.ImageService
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.subscription.CredentialCipher
import fr.swisaif.tayef.server.subscription.SubscriptionService
import fr.swisaif.tayef.server.subscription.SubscriptionStore
import fr.swisaif.tayef.server.stream.PlaybackLimiter
import fr.swisaif.tayef.server.stream.StreamRelay
import fr.swisaif.tayef.server.subscription.XtreamClient
import fr.swisaif.tayef.server.sync.SyncService
import fr.swisaif.tayef.server.sync.SyncStore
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
    // Réduction des images (#168) : ImageIO sans écran, avant le chargement de toute classe d'image.
    System.setProperty("java.awt.headless", "true")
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
    // Catalogue du Direct (#164) : même client gardé que la vérification, mais ses propres limites (réponses de plusieurs Mio).
    val catalog = CatalogSync(
        source = subscriptions::source,
        store = CatalogStore(dataSource),
        http = GuardedClient(readTimeoutMs = 30_000, callTimeoutMs = 900_000, maxConcurrent = 2),
        clock = clock,
        refreshMs = config.catalogRefreshHours * 60L * 60 * 1000,
    )
    subscriptions.attach(catalog)
    // Suppression d'un compte (#216) : sa synchronisation s'arrête d'abord, comme au changement d'abonnement.
    auth.attach(catalog)
    catalog.startScheduler()
    // Reprise et favoris partagés avec la box (#170), rangés sous la source de l'abonnement du compte.
    val sync = SyncService(subscriptions::sourceId, SyncStore(dataSource), clock)
    // Connexion de la box par code (#171) : essais de validation limités par compte, séparément des connexions.
    val devices = DeviceService(DeviceStore(dataSource), clock, approvals = LoginThrottle(clock))
    // Images réduites (#168) : client gardé à part (5 Mio, délais courts), autant de places que de téléchargements simultanés.
    val images = ImageService(
        CatalogStore(dataSource),
        ImageCache(java.nio.file.Path.of(config.imageCacheDir), config.imageCacheMb * 1024L * 1024L, clock),
        GuardedClient(connectTimeoutMs = 5_000, readTimeoutMs = 10_000, callTimeoutMs = 15_000, maxConcurrent = ImageService.FETCH_SLOTS),
        clock,
    )
    // Relais vidéo (#169) : client gardé sans durée totale (un film dure des heures, le Direct ne finit pas), délai de
    // lecture de 30 s entre deux paquets, 64 lectures ouvertes au plus pour tout le serveur ; 2 contenus par compte.
    val stream = StreamRelay(
        subscriptions::source,
        dataSource,
        GuardedClient(connectTimeoutMs = 5_000, readTimeoutMs = 30_000, callTimeoutMs = 0, maxConcurrent = 64),
        PlaybackLimiter(clock),
    )
    Runtime.getRuntime().addShutdownHook(Thread { images.close(); catalog.close(); dataSource.close() })
    embeddedServer(Netty, host = config.host, port = config.port) {
        tayefModule(
            dataSource, auth, config.publicOrigin, subscriptions, catalog,
            sync = sync, devices = devices, images = images, clientGuard = ClientGuard(config.trustedProxies, clock),
            search = SearchService(CatalogStore(dataSource)), stream = stream,
            browse = BrowseService(CatalogStore(dataSource), BrowseStore(dataSource)), playTestSource = subscriptions::sourceId,
            variants = VariantsService(CatalogStore(dataSource)),
        )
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
