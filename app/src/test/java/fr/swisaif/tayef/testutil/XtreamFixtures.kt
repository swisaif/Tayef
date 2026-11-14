package fr.swisaif.tayef.testutil

/**
 * Corps JSON fictifs du serveur Xtream, par action. Aucun vrai contenu, aucune vraie URL : les icônes sont de simples
 * noms de fichier (jamais un domaine), pour que « le cache disque ne contient aucun domaine ni identifiant » reste vérifiable.
 */
object XtreamFixtures {

    const val LIVE_CATEGORIES = "get_live_categories"
    const val LIVE_STREAMS = "get_live_streams"
    const val VOD_CATEGORIES = "get_vod_categories"
    const val VOD_STREAMS = "get_vod_streams"
    const val SERIES_CATEGORIES = "get_series_categories"
    const val SERIES = "get_series"

    fun array(vararg elements: String): String = elements.joinToString(",", "[", "]")

    /** Contenu A : 3 chaînes, 3 films, 3 séries (avec dates d'ajout variées). */
    fun contentA(): Map<String, String> = mapOf(
        LIVE_CATEGORIES to array(
            """{"category_id":"1","category_name":"Chaînes Tunisiennes","parent_id":0}""",
            """{"category_id":"2","category_name":"beIN SPORTS","parent_id":0}""",
        ),
        LIVE_STREAMS to array(
            """{"num":1,"name":"TN1 HD","stream_id":101,"stream_icon":"tn1.png","category_id":"1"}""",
            """{"num":2,"name":"TN2","stream_id":102,"stream_icon":"","category_id":"1"}""",
            """{"num":3,"name":"BEIN 1","stream_id":103,"stream_icon":"","category_id":"2"}""",
        ),
        VOD_CATEGORIES to array(
            """{"category_id":"10","category_name":"Action"}""",
            """{"category_id":"20","category_name":"Drame"}""",
        ),
        VOD_STREAMS to array(
            """{"stream_id":"201","name":"Film A","stream_icon":"a.png","rating":"7.5","container_extension":"mkv","category_id":"10","added":"1700000000"}""",
            """{"stream_id":"202","name":"Film B","stream_icon":"","rating":"6","container_extension":"mp4","category_id":"10","added":"1600000000000"}""",
            """{"stream_id":"203","name":"Film C","stream_icon":"","rating":"","container_extension":"","category_id":"20","added":"abc"}""",
        ),
        SERIES_CATEGORIES to array(
            """{"category_id":"30","category_name":"Séries FR"}""",
        ),
        SERIES to array(
            """{"series_id":"301","name":"Série A","cover":"","rating":"8","category_id":"30","added":"1650000000","last_modified":"1690000000"}""",
            """{"series_id":"302","name":"Série B","cover":"","rating":"7","category_id":"30","added":"","last_modified":"1690000000"}""",
            """{"series_id":"303","name":"Série C","cover":"","rating":"5","category_id":"30","added":"abc","last_modified":"0"}""",
        ),
    )

    /** Contenu B : une version « actualisée » différente de A pour chaque section. */
    fun contentB(): Map<String, String> = mapOf(
        LIVE_CATEGORIES to array(
            """{"category_id":"1","category_name":"Chaînes Tunisiennes"}""",
            """{"category_id":"3","category_name":"Cinéma"}""",
        ),
        LIVE_STREAMS to array(
            """{"num":1,"name":"TN1 HD v2","stream_id":101,"stream_icon":"tn1.png","category_id":"1"}""",
            """{"num":4,"name":"TN4","stream_id":104,"stream_icon":"","category_id":"3"}""",
        ),
        VOD_CATEGORIES to array(
            """{"category_id":"10","category_name":"Action"}""",
            """{"category_id":"40","category_name":"Comédie"}""",
        ),
        VOD_STREAMS to array(
            """{"stream_id":"201","name":"Film A remasterisé","stream_icon":"a.png","rating":"8.0","container_extension":"mkv","category_id":"10","added":"1700000000"}""",
            """{"stream_id":"204","name":"Film D","stream_icon":"","rating":"5","container_extension":"mp4","category_id":"40","added":"1699000000"}""",
        ),
        SERIES_CATEGORIES to array(
            """{"category_id":"30","category_name":"Séries FR"}""",
        ),
        SERIES to array(
            """{"series_id":"301","name":"Série A (saison 2)","cover":"","rating":"8","category_id":"30","added":"1650000000","last_modified":"1695000000"}""",
        ),
    )

    /** Contenu d'une autre source (pour vérifier que deux sources ne mélangent jamais leurs caches). */
    fun contentOtherSource(): Map<String, String> = mapOf(
        LIVE_CATEGORIES to array("""{"category_id":"900","category_name":"Autre source"}"""),
        LIVE_STREAMS to array("""{"num":1,"name":"Chaîne autre source","stream_id":9001,"stream_icon":"","category_id":"900"}"""),
        VOD_CATEGORIES to array("""{"category_id":"901","category_name":"Autres films"}"""),
        VOD_STREAMS to array(
            """{"stream_id":"9101","name":"Film autre source","stream_icon":"","rating":"1","container_extension":"mp4","category_id":"901","added":"1600000000"}""",
        ),
        SERIES_CATEGORIES to array("""{"category_id":"902","category_name":"Autres séries"}"""),
        SERIES to array("""{"series_id":"9201","name":"Série autre source","cover":"","rating":"1","category_id":"902"}"""),
    )

    /** Toutes les listes vides. */
    fun emptyContent(): Map<String, String> = mapOf(
        LIVE_CATEGORIES to "[]",
        LIVE_STREAMS to "[]",
        VOD_CATEGORIES to "[]",
        VOD_STREAMS to "[]",
        SERIES_CATEGORIES to "[]",
        SERIES to "[]",
    )
}
