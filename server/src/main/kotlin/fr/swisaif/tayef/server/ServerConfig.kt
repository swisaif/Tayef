package fr.swisaif.tayef.server

/**
 * Configuration du serveur, lue dans les variables d'environnement (ticket #155) : rien de secret dans le dépôt, et
 * jamais affichée en clair dans un journal ([DatabaseConfig.toString] masque tout).
 *
 * - `TAYEF_DB_URL`, `TAYEF_DB_USER`, `TAYEF_DB_PASSWORD` : base PostgreSQL (obligatoires) ;
 * - `TAYEF_HOST` (défaut `127.0.0.1`, seulement la machine elle-même) et `TAYEF_PORT` (défaut 8080) ;
 * - `TAYEF_PUBLIC_ORIGIN` (obligatoire) : adresse publique du site, `https://domaine` (ou `http://localhost:port` en
 *   développement), sans chemin ; les requêtes qui modifient quelque chose doivent venir de là (#157).
 */
data class ServerConfig(val host: String, val port: Int, val publicOrigin: String, val database: DatabaseConfig) {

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
        )

        private val ORIGIN = Regex("""^(https://[a-z0-9.-]+(:\d{1,5})?|http://(localhost|127\.0\.0\.1)(:\d{1,5})?)$""")

        private fun Map<String, String>.required(name: String): String =
            this[name]?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Variable d'environnement manquante : $name")
    }
}

/** Accès à la base. Jamais affiché : l'adresse, l'utilisateur et le mot de passe sont masqués. */
class DatabaseConfig(val url: String, val user: String, val password: String) {
    override fun toString(): String = "DatabaseConfig(<masqué>)"
}
