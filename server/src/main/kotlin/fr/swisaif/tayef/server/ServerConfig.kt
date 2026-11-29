package fr.swisaif.tayef.server

import fr.swisaif.tayef.server.auth.TrustedProxies
import fr.swisaif.tayef.server.subscription.CredentialKey

/**
 * Configuration du serveur, lue dans les variables d'environnement (ticket #155) : rien de secret dans le dépôt, et
 * jamais affichée en clair dans un journal ([DatabaseConfig.toString] masque tout).
 *
 * - `TAYEF_DB_URL`, `TAYEF_DB_USER`, `TAYEF_DB_PASSWORD` : base PostgreSQL (obligatoires) ;
 * - `TAYEF_HOST` (défaut `127.0.0.1`, seulement la machine elle-même) et `TAYEF_PORT` (défaut 8080) ;
 * - `TAYEF_PUBLIC_ORIGIN` (obligatoire) : adresse publique du site, `https://domaine` (ou `http://localhost:port` en
 *   développement), sans chemin ; les requêtes qui modifient quelque chose doivent venir de là (#157) ;
 * - `TAYEF_CREDENTIALS_KEY` (obligatoire) : clé de chiffrement des abonnements Xtream, 32 octets en base64
 *   (`openssl rand -base64 32`), jamais dans la base ni dans Git (#160) ; le serveur refuse de démarrer sans elle ;
 * - `TAYEF_CATALOG_REFRESH_HOURS` (facultatif, 1 à 168, défaut 12) : heures entre deux synchronisations du catalogue (#164) ;
 * - `TAYEF_TRUSTED_PROXIES` (facultatif, aucun par défaut) : proxys de confiance (adresses ou plages CIDR, ex. Caddy) dont
 *   l'en-tête `X-Forwarded-For` donne l'adresse réelle du client (#162) ;
 * - `TAYEF_IMAGE_CACHE_DIR` (facultatif, défaut `/tmp/tayef-images`) et `TAYEF_IMAGE_CACHE_MB` (facultatif, 16 à 100 000, défaut 512) :
 *   cache disque des images réduites (#168) ; le dossier doit être écrivable par le serveur (volume en production).
 */
data class ServerConfig(
    val host: String,
    val port: Int,
    val publicOrigin: String,
    val database: DatabaseConfig,
    val credentialKey: CredentialKey,
    /** Heures entre deux synchronisations du catalogue d'un abonnement (#164). */
    val catalogRefreshHours: Int = DEFAULT_REFRESH_HOURS,
    /** Proxys de confiance pour l'adresse réelle du client (#162). */
    val trustedProxies: TrustedProxies = TrustedProxies.NONE,
    /** Dossier du cache disque des images réduites et sa taille maximale en Mio (#168). */
    val imageCacheDir: String = DEFAULT_IMAGE_DIR,
    val imageCacheMb: Int = DEFAULT_IMAGE_MB,
) {

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): ServerConfig = ServerConfig(
            host = env["TAYEF_HOST"]?.takeIf { it.isNotBlank() } ?: "127.0.0.1",
            port = env["TAYEF_PORT"]?.let { raw ->
                raw.toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalStateException("TAYEF_PORT invalide")
            } ?: 8080,
            publicOrigin = env.required("TAYEF_PUBLIC_ORIGIN").also { origin ->
                if (!ORIGIN.matches(origin)) throw IllegalStateException("TAYEF_PUBLIC_ORIGIN invalide (https://domaine, sans chemin)")
            },
            database = DatabaseConfig(
                url = env.required("TAYEF_DB_URL"),
                user = env.required("TAYEF_DB_USER"),
                password = env.required("TAYEF_DB_PASSWORD"),
            ),
            credentialKey = CredentialKey.parse(env.required("TAYEF_CREDENTIALS_KEY")),
            catalogRefreshHours = env["TAYEF_CATALOG_REFRESH_HOURS"]?.let { raw ->
                raw.toIntOrNull()?.takeIf { it in 1..MAX_REFRESH_HOURS } ?: throw IllegalStateException("TAYEF_CATALOG_REFRESH_HOURS invalide (1 à 168)")
            } ?: DEFAULT_REFRESH_HOURS,
            trustedProxies = TrustedProxies.parse(env["TAYEF_TRUSTED_PROXIES"]),
            imageCacheDir = env["TAYEF_IMAGE_CACHE_DIR"]?.also { if (it.isBlank()) throw IllegalStateException("TAYEF_IMAGE_CACHE_DIR vide") } ?: DEFAULT_IMAGE_DIR,
            imageCacheMb = env["TAYEF_IMAGE_CACHE_MB"]?.let { raw ->
                raw.toIntOrNull()?.takeIf { it in 16..MAX_IMAGE_MB } ?: throw IllegalStateException("TAYEF_IMAGE_CACHE_MB invalide (16 à 100000)")
            } ?: DEFAULT_IMAGE_MB,
        )

        const val DEFAULT_REFRESH_HOURS = 12
        const val DEFAULT_IMAGE_DIR = "/tmp/tayef-images"
        const val DEFAULT_IMAGE_MB = 512
        private const val MAX_IMAGE_MB = 100_000
        private const val MAX_REFRESH_HOURS = 168

        private val ORIGIN = Regex("""^(https://[a-z0-9.-]+(:\d{1,5})?|http://(localhost|127\.0\.0\.1)(:\d{1,5})?)$""")

        private fun Map<String, String>.required(name: String): String =
            this[name]?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Variable d'environnement manquante : $name")
    }
}

/** Accès à la base. Jamais affiché : l'adresse, l'utilisateur et le mot de passe sont masqués. */
class DatabaseConfig(val url: String, val user: String, val password: String) {
    override fun toString(): String = "DatabaseConfig(<masqué>)"
}
