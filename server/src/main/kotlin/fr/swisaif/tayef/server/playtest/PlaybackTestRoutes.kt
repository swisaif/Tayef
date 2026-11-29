package fr.swisaif.tayef.server.playtest

import fr.swisaif.tayef.server.auth.AccountRole
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.forbidden
import fr.swisaif.tayef.server.auth.sessionToken
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.sql.DataSource

/** Un contenu proposé à l'essai : jamais d'adresse, seulement le type, l'identifiant du catalogue et un nom. */
class PlayTestItem(val kind: String, val id: String, val name: String, val extension: String?)

/**
 * Page de test de lecture (ticket #175, étape 2), **réservée à l'administrateur** : elle essaie de lire, dans le navigateur
 * qui l'ouvre, quelques contenus du catalogue du compte **à travers le relais** (`/stream`, #169), et écrit un résumé à
 * copier dans le ticket. Rien n'est enregistré côté serveur.
 *
 * - Films et épisodes : lecteur vidéo du navigateur.
 * - Direct (MPEG-TS) : lecteur du navigateur, ou `mpegts.js` [MPEGTS_VERSION] chargé **à la demande** depuis jsDelivr avec
 *   son empreinte (`integrity`) : le navigateur refuse tout autre fichier, et la page n'attend jamais jsDelivr.
 * - Politique de contenu stricte ([CSP]) : scripts du site et de jsDelivr seulement, aucun script en ligne.
 */
fun Route.playbackTestRoutes(auth: AuthService, dataSource: DataSource, sourceId: suspend (Long) -> String?) {
    get("/test/lecture") {
        val account = auth.current(call.sessionToken())
        if (account == null) {
            // Pas encore de pages web de connexion (#177) : un petit formulaire qui passe par `/api/session`.
            call.secured()
            return@get call.respondText(loginPage(), ContentType.Text.Html.withCharset(Charsets.UTF_8))
        }
        if (account.role != AccountRole.ADMIN) return@get call.forbidden()
        val source = sourceId(account.id)
        val items = source?.let { withContext(Dispatchers.IO) { catalogSample(dataSource, it) } }.orEmpty()
        call.secured()
        call.respondText(page(source != null, items), ContentType.Text.Html.withCharset(Charsets.UTF_8))
    }
    // Script et style : rien de secret, servis aussi à la page de connexion.
    get("/test/lecture.js") {
        call.secured()
        call.respondText(resource("page.js"), ContentType.Text.JavaScript.withCharset(Charsets.UTF_8))
    }
    get("/test/lecture.css") {
        call.secured()
        call.respondText(resource("page.css"), ContentType.Text.CSS.withCharset(Charsets.UTF_8))
    }
}

/** Version de `mpegts.js` (npm, licence Apache-2.0, publiée le 14/08/2026) et empreinte SHA-384 de `dist/mpegts.js`. */
const val MPEGTS_VERSION = "1.8.2"
const val MPEGTS_INTEGRITY = "sha384-sQp+4cJv0jChNCYvgy6W0RSfQZB/w6d3ZTDoIBlY4Uorfw4PLS56T2yM2z47bSkl"
const val MPEGTS_URL = "https://cdn.jsdelivr.net/npm/mpegts.js@$MPEGTS_VERSION/dist/mpegts.js"

const val CSP = "default-src 'none'; script-src 'self' https://cdn.jsdelivr.net; style-src 'self'; media-src 'self' blob:; " +
    "connect-src 'self'; img-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

private fun ApplicationCall.secured() {
    response.header("Content-Security-Policy", CSP)
    response.header(HttpHeaders.CacheControl, "no-store")
}

private fun resource(name: String): String =
    PlayTestItem::class.java.getResourceAsStream("/test-lecture/$name")!!.use { it.readBytes().toString(Charsets.UTF_8) }

/** Quelques contenus de la copie du catalogue : 6 chaînes, 8 films (extensions variées), 4 épisodes déjà gardés. */
internal fun catalogSample(dataSource: DataSource, sourceId: String): List<PlayTestItem> = dataSource.connection.use { c ->
    fun query(sql: String, read: (java.sql.ResultSet) -> PlayTestItem): List<PlayTestItem> = c.prepareStatement(sql).use { st ->
        st.setString(1, sourceId)
        st.executeQuery().use { rs -> buildList { while (rs.next()) add(read(rs)) } }
    }
    val live = query("SELECT stream_id, name FROM live_stream WHERE source_id = ? ORDER BY position LIMIT 6") {
        PlayTestItem("live", it.getString(1), it.getString(2), "ts")
    }
    val movies = query("SELECT stream_id, name, extension FROM vod_stream WHERE source_id = ? ORDER BY position LIMIT 200") {
        PlayTestItem("movie", it.getString(1), it.getString(2), it.getString(3))
    }.groupBy { it.extension?.lowercase() }.values.flatMap { it.take(2) }.take(8)
    val episodes = query("SELECT episode_id, coalesce(title, episode_id), extension FROM series_episode WHERE source_id = ? ORDER BY series_id, position LIMIT 4") {
        PlayTestItem("episode", it.getString(1), it.getString(2), it.getString(3))
    }
    live + movies + episodes
}

internal fun loginPage(): String = buildString {
    append("<!doctype html>\n<html lang=\"fr\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<title>Tayef — test de lecture</title><link rel=\"stylesheet\" href=\"/test/lecture.css\"></head><body>")
    append("<h1>Test de lecture</h1><p>Connexion de l'administrateur.</p>")
    append("<form id=\"connexion\"><p><label>Adresse e-mail<br><input name=\"email\" type=\"email\" autocomplete=\"username\" required></label></p>")
    append("<p><label>Mot de passe<br><input name=\"password\" type=\"password\" autocomplete=\"current-password\" required></label></p>")
    append("<p><button type=\"submit\">Se connecter</button></p></form><p id=\"message\" role=\"status\"></p>")
    append("<script src=\"/test/lecture.js\"></script></body></html>\n")
}

internal fun page(hasSubscription: Boolean, items: List<PlayTestItem>): String = buildString {
    append("<!doctype html>\n<html lang=\"fr\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<title>Tayef — test de lecture</title><link rel=\"stylesheet\" href=\"/test/lecture.css\"></head>")
    // mpegts.js n'est chargé qu'à la demande (mode « mpegts.js » du Direct), avec son empreinte : la page n'attend jamais jsDelivr.
    append("<body data-mpegts=\"").append(MPEGTS_URL.html()).append("\" data-mpegts-integrity=\"").append(MPEGTS_INTEGRITY.html()).append("\">")
    append("<h1>Test de lecture</h1>")
    append("<p>Page réservée à l'administrateur (ticket #175). Chaque essai lit un contenu de votre catalogue <strong>à travers le relais</strong> du serveur. ")
    append("À la fin, « Copier le résultat » et coller le texte dans le ticket #175 (il ne contient ni adresse ni identifiant).</p>")
    append("<section><h2>Ce navigateur</h2><ul id=\"capacites\"></ul></section>")
    if (!hasSubscription) {
        append("<section><h2>Abonnement</h2><p class=\"alerte\">Aucun abonnement Xtream sur ce compte : l'enregistrer ici ")
        append("(il est vérifié chez le fournisseur, puis chiffré ; il n'est plus jamais affiché).</p>")
        append("<form id=\"abonnement\"><p><label>Adresse du serveur IPTV<br><input name=\"serverUrl\" type=\"url\" autocomplete=\"off\" required></label></p>")
        append("<p><label>Utilisateur<br><input name=\"username\" autocomplete=\"off\" required></label></p>")
        append("<p><label>Mot de passe<br><input name=\"password\" type=\"password\" autocomplete=\"off\" required></label></p>")
        append("<p><button type=\"submit\">Vérifier et enregistrer</button></p></form>")
        append("<p id=\"message\" role=\"status\"></p></section>")
    } else {
        append("<p id=\"catalogue\" role=\"status\"></p>")
    }
    section("Direct", items.filter { it.kind == "live" }, "Aucune chaîne dans le catalogue.") {
        append("<p><label><input type=\"radio\" name=\"mode\" value=\"natif\" checked> lecteur du navigateur</label> ")
        append("<label><input type=\"radio\" name=\"mode\" value=\"mpegts\"> mpegts.js $MPEGTS_VERSION</label></p>")
    }
    section("Films", items.filter { it.kind == "movie" }, "Aucun film dans le catalogue.")
    section("Épisodes", items.filter { it.kind == "episode" }, "Aucun épisode gardé pour l'instant (les épisodes d'une série se chargent quand elle est ouverte depuis le web, #167). Un film suffit pour la mesure : même transport.")
    append("<section><h2>Lecture</h2><video id=\"video\" controls playsinline muted></video>")
    append("<p><button id=\"avance\" type=\"button\">Avancer au milieu</button> <button id=\"arreter\" type=\"button\">Arrêter</button> ")
    append("<button id=\"copier\" type=\"button\">Copier le résultat</button></p><pre id=\"journal\"></pre></section>")
    append("<script src=\"/test/lecture.js\"></script></body></html>\n")
}

private fun StringBuilder.section(title: String, items: List<PlayTestItem>, empty: String, extra: StringBuilder.() -> Unit = {}) {
    append("<section><h2>").append(title).append("</h2>")
    extra()
    if (items.isEmpty()) {
        append("<p>").append(empty).append("</p>")
    } else {
        append("<ul class=\"essais\">")
        for (item in items) {
            append("<li><button type=\"button\" class=\"essai\" data-kind=\"").append(item.kind.html()).append("\" data-id=\"").append(item.id.html())
                .append("\" data-ext=\"").append(item.extension.orEmpty().html()).append("\">").append(item.name.html())
            item.extension?.takeIf { it.isNotBlank() }?.let { append(" <span class=\"ext\">").append(it.html()).append("</span>") }
            append("</button></li>")
        }
        append("</ul>")
    }
    append("</section>")
}

/** Texte sûr dans du HTML (contenu et attributs entre guillemets doubles). */
internal fun String.html(): String = buildString(length) {
    for (ch in this@html) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }
}
