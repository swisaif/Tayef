package fr.swisaif.tayef.testutil

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Faux serveur Xtream : un intercepteur OkHttp qui répond avec des corps JSON FICTIFS selon le paramètre `action`
 * de l'URL. L'intercepteur ne délègue jamais à `chain.proceed` : aucun accès réseau réel, jamais.
 *
 * - [requests] : actions demandées, dans l'ordre ; [urls] : URLs complètes (pour prouver que les identifiants fictifs
 *   étaient bien présents dans la requête, donc qu'une fuite éventuelle serait détectée) ;
 * - [failure] : exception à lever (réseau coupé) ; [statusCode] : code HTTP renvoyé ;
 * - [beforeResponse] : crochet appelé (sur le thread de la requête) avant de répondre, pour bloquer ou observer.
 */
class FakeXtreamServer(content: Map<String, String> = XtreamFixtures.contentA()) {

    val requests = CopyOnWriteArrayList<String>()
    val urls = CopyOnWriteArrayList<String>()
    private val bodies = ConcurrentHashMap<String, String>().apply { putAll(content) }

    @Volatile
    var statusCode: Int = 200

    @Volatile
    var failure: IOException? = null

    @Volatile
    var beforeResponse: ((String) -> Unit)? = null

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(
            Interceptor { chain ->
                val request = chain.request()
                val action = request.url.queryParameter("action").orEmpty()
                requests += action
                urls += request.url.toString()
                beforeResponse?.invoke(action)
                failure?.let { throw it }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message("fixture")
                    .body((bodies[action] ?: "[]").toResponseBody("application/json".toMediaType()))
                    .build()
            },
        )
        .build()

    /** Remplace tous les corps de réponse. */
    fun setContent(content: Map<String, String>) {
        bodies.clear()
        bodies.putAll(content)
    }

    /** Toutes les listes deviennent vides (`[]`). */
    fun setEmpty() = setContent(XtreamFixtures.emptyContent())

    fun requestCount(action: String): Int = requests.count { it == action }

    fun clearRequests() {
        requests.clear()
        urls.clear()
    }
}
