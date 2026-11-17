package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regroupement des catalogues en grands groupes et filtres, sur des **catégories fictives** reproduisant les formes de noms
 * rencontrées (préfixes de langue, noms de plateformes, noms arabes) : aucune donnée de source réelle.
 */
class CatalogLayoutBuilderTest {

    private fun cats(vararg pairs: Pair<String, String>) = pairs.map { Category(it.first, it.second) }

    private fun layout(type: ContentType, categories: List<Category>, counts: Map<String?, Int>) =
        CatalogLayoutBuilder.build(type, categories, counts)

    // ------------------------------------------------------------------ Films

    private val movieCategories = cats(
        "1" to "AR | Action", "2" to "أفلام عربية", "3" to "FR | Comédie", "4" to "EN | Drama",
        "5" to "Foreign Movies Arabic Subtitles", "6" to "Documentaires", "7" to "Films tunisiens", "8" to "ARABIC MOVIES 4K",
        "9" to "Vide",
    )
    private val movieCounts: Map<String?, Int> = mapOf(
        "1" to 10, "2" to 20, "3" to 30, "4" to 40, "5" to 50, "6" to 60, "7" to 70, "8" to 80, "9" to 0,
        null to 5, // éléments sans catégorie
        "999" to 3, // catégorie absente de la liste du serveur
    )

    @Test
    fun `movies split into latest, Arabic, Tunisian films and the rest, nothing is lost`() {
        val layout = layout(ContentType.MOVIE, movieCategories, movieCounts)
        val latest = layout.group(GroupId.MOVIES_LATEST)!!
        val arabic = layout.group(GroupId.ARABIC_MOVIES)!!
        val tunisian = layout.group(GroupId.MOVIES_TUNISIAN)!!
        val other = layout.group(GroupId.OTHER_MOVIES)!!

        assertEquals(listOf(GroupId.MOVIES_LATEST, GroupId.ARABIC_MOVIES, GroupId.MOVIES_TUNISIAN, GroupId.OTHER_MOVIES), layout.groups.map { it.id })
        assertEquals("Derniers films : tous les films", CategoryScope.All, latest.scope)
        assertEquals(movieCounts.values.sum(), latest.itemCount)
        assertEquals(CategoryScope.Only(setOf("1", "2", "8")), arabic.scope)
        assertEquals(10 + 20 + 80, arabic.itemCount)
        assertEquals("« Films tunisiens » : pays dans le nom", CategoryScope.Only(setOf("7")), tunisian.scope)
        assertEquals("tout le reste, sans catégorie et catégorie inconnue compris", CategoryScope.AllExcept(setOf("1", "2", "8", "7")), other.scope)
        assertEquals("aucun contenu perdu", movieCounts.values.sum(), arabic.itemCount + tunisian.itemCount + other.itemCount)
        // Chaque catégorie du serveur est accessible : retenue par exactement un des groupes thématiques ou par « Autres ».
        (movieCategories.map { it.id } + "999").forEach { id ->
            val holders = listOf(arabic, tunisian, other).count { it.scope.accepts(id) }
            assertEquals("catégorie $id", 1, holders)
        }
        assertTrue("éléments sans catégorie", other.scope.accepts(null))
    }

    @Test
    fun `subtitle categories and country-only names are not Arabic films`() {
        val m = CatalogGroupRules.ARABIC_MOVIES
        assertTrue(m.matches("AR | Action"))
        assertTrue(m.matches("Films Arabes"))
        assertTrue(m.matches("Aflem 3arabi"))
        assertTrue(m.matches("أفلام عربية"))
        assertTrue(m.matches("Comédie AR"))
        assertFalse("sous-titres", m.matches("Films anglais sous-titrés arabe"))
        assertFalse("sous-titres", m.matches("Foreign Movies Arabic Subtitles"))
        assertFalse("مترجم", m.matches("أفلام أجنبية مترجمة عربي"))
        assertFalse("pays seul", m.matches("Films tunisiens"))
        assertFalse("jeton entier seulement", m.matches("Arabesque"))
        assertFalse("code au milieu", m.matches("Film ar sable"))
    }

    @Test
    fun `genre options come from the original category names, only for groups with several categories`() {
        val layout = layout(ContentType.MOVIE, movieCategories, movieCounts)
        val arabic = layout.group(GroupId.ARABIC_MOVIES)!!
        val other = layout.group(GroupId.OTHER_MOVIES)!!

        assertEquals(listOf("AR | Action", "أفلام عربية", "ARABIC MOVIES 4K"), arabic.filters.map { it.categoryName })
        assertTrue(arabic.filters.all { it.dimension == FilterDimension.CATEGORY && it.key == null })
        assertEquals("catégories vides masquées", setOf("3", "4", "5", "6"), other.filters.flatMap { it.categoryIds }.toSet())
        assertEquals("noms d'origine conservés", "Documentaires", other.filters.first { it.categoryIds == setOf("6") }.categoryName)

        val single = layout(ContentType.MOVIE, cats("1" to "AR | Action", "2" to "Comédie"), mapOf("1" to 3, "2" to 4))
        assertTrue("un seul genre : aucun filtre inutile", single.group(GroupId.ARABIC_MOVIES)!!.filters.isEmpty())
    }

    @Test
    fun `a group identical to latest films is never shown twice`() {
        val none = layout(ContentType.MOVIE, cats("1" to "Action", "2" to "Drame"), mapOf("1" to 3, "2" to 4))
        assertEquals("« Autres catégories » = tout : doublon de Derniers films", listOf(GroupId.MOVIES_LATEST), none.groups.map { it.id })

        val all = layout(ContentType.MOVIE, cats("1" to "AR | Action", "2" to "أفلام عربية"), mapOf("1" to 3, "2" to 4))
        assertEquals("films tous arabes : doublon de Derniers films", listOf(GroupId.MOVIES_LATEST), all.groups.map { it.id })

        assertTrue(layout(ContentType.MOVIE, movieCategories, emptyMap()).groups.isEmpty())
        assertTrue(layout(ContentType.MOVIE, emptyList(), emptyMap()).groups.isEmpty())
    }

    // ----------------------------------------------------------------- Séries

    private val seriesCategories = cats(
        "1" to "NETFLIX | EN", "2" to "Apple TV+ | EN", "3" to "FR | Séries", "4" to "Disney+", "5" to "International",
        "6" to "Séries Turques TR", "7" to "Divers", "8" to "NETFLIX FR", "9" to "Prime Video", "10" to "Vide NETFLIX",
    )
    private val seriesCounts: Map<String?, Int> = mapOf(
        "1" to 5, "2" to 6, "3" to 7, "4" to 8, "5" to 9, "6" to 10, "7" to 11, "8" to 12, "9" to 13, "10" to 0, null to 2,
    )

    @Test
    fun `latest series hold every series with language and platform as independent filters`() {
        val layout = layout(ContentType.SERIES, seriesCategories, seriesCounts)
        val group = layout.group(GroupId.SERIES)!!

        // Ticket #5 : « Dernières séries » d'abord, puis les groupes thématiques présents (ni arabe ni anime ici).
        assertEquals(
            listOf(GroupId.SERIES, GroupId.SERIES_ENGLISH, GroupId.SERIES_NETFLIX, GroupId.SERIES_APPLE, GroupId.SERIES_OTHER),
            layout.groups.map { it.id },
        )
        assertEquals(CategoryScope.All, group.scope)
        assertEquals("toutes les séries, sans catégorie comprises", seriesCounts.values.sum(), group.itemCount)

        val languages = group.optionsOf(FilterDimension.LANGUAGE)
        assertEquals(listOf(FilterKey.LANG_ENGLISH, FilterKey.LANG_FRENCH, FilterKey.LANG_TURKISH), languages.map { it.key })
        assertEquals("Anglais / International", setOf("1", "2", "5"), languages.first().categoryIds)

        val platforms = group.optionsOf(FilterDimension.PLATFORM)
        assertEquals(
            listOf(FilterKey.PLATFORM_NETFLIX, FilterKey.PLATFORM_APPLE, FilterKey.PLATFORM_DISNEY, FilterKey.PLATFORM_PRIME),
            platforms.map { it.key },
        )
        assertEquals(setOf("1", "8"), platforms.first().categoryIds)
        assertEquals("langue d'abord, plateformes ensuite", listOf(FilterDimension.LANGUAGE, FilterDimension.PLATFORM), group.dimensions)
    }

    @Test
    fun `language and platform are not exclusive and combine by intersection`() {
        val group = layout(ContentType.SERIES, seriesCategories, seriesCounts).group(GroupId.SERIES)!!
        val english = group.optionsOf(FilterDimension.LANGUAGE).first { it.key == FilterKey.LANG_ENGLISH }
        val netflix = group.optionsOf(FilterDimension.PLATFORM).first { it.key == FilterKey.PLATFORM_NETFLIX }
        val french = group.optionsOf(FilterDimension.LANGUAGE).first { it.key == FilterKey.LANG_FRENCH }

        assertTrue("« NETFLIX | EN » est à la fois anglais et Netflix", "1" in english.categoryIds && "1" in netflix.categoryIds)
        assertEquals(CategoryScope.All, group.scopeFor(emptyList()))
        assertEquals(CategoryScope.Only(setOf("1")), group.scopeFor(listOf(english, netflix)))
        assertEquals(CategoryScope.Only(setOf("8")), group.scopeFor(listOf(french, netflix)))
        assertEquals("une seule dimension", CategoryScope.Only(setOf("1", "8")), group.scopeFor(listOf(netflix)))
    }

    @Test
    fun `no platform is invented and unmatched categories stay reachable`() {
        val plain = layout(ContentType.SERIES, cats("1" to "Séries 2024", "2" to "Drames"), mapOf("1" to 4, "2" to 5)).group(GroupId.SERIES)!!
        assertTrue("aucun filtre sans nom reconnu", plain.filters.isEmpty())
        assertEquals(CategoryScope.All, plain.scope)
        assertTrue(plain.scope.accepts("1") && plain.scope.accepts("2") && plain.scope.accepts(null))

        val names = CatalogGroupRules.PLATFORMS.map { it.first }
        assertFalse("aucune plateforme déduite d'un titre", names.isEmpty())
        assertNull(layout(ContentType.SERIES, emptyList(), emptyMap()).group(GroupId.SERIES))
    }

    // ------------------------------------------------------------------- Live

    private val liveCategories = cats(
        "1" to "TUNISIE | Nationales", "2" to "Tunisia Sport", "3" to "ALGÉRIE", "4" to "MAROC | Chaînes",
        "5" to "BEIN SPORTS FR", "6" to "BEIN SPORTS AR", "7" to "Coupe du Monde 2026", "8" to "Ligue des Champions",
        "9" to "SPORT | Divers", "10" to "NEWS | Actualités", "11" to "Cinéma FR", "12" to "Documentaires",
        "13" to "Kids | Jeunesse", "14" to "Radio", "15" to "Vide",
    )
    private val liveCounts: Map<String?, Int> = mapOf(
        "1" to 10, "2" to 11, "3" to 12, "4" to 13, "5" to 14, "6" to 15, "7" to 16, "8" to 17, "9" to 18, "10" to 19,
        "11" to 20, "12" to 21, "13" to 22, "14" to 23, "15" to 0, null to 4,
    )

    @Test
    fun `live shows the requested groups in order and ends with all channels`() {
        val layout = layout(ContentType.LIVE, liveCategories, liveCounts)

        assertEquals(
            listOf(
                GroupId.LIVE_MAGHREB, GroupId.LIVE_BEIN, GroupId.LIVE_SPORT, GroupId.LIVE_NEWS,
                GroupId.LIVE_ENTERTAINMENT, GroupId.LIVE_DOC_KIDS, GroupId.LIVE_ALL,
            ),
            layout.groups.map { it.id },
        )
        val all = layout.group(GroupId.LIVE_ALL)!!
        assertEquals(CategoryScope.All, all.scope)
        assertEquals("inclut les non classées et sans catégorie", liveCounts.values.sum(), all.itemCount)
        assertTrue(all.scope.accepts("14") && all.scope.accepts(null))
    }

    @Test
    fun `a category belongs to at most one themed group, tunisian ones come first in the Maghreb group`() {
        val layout = layout(ContentType.LIVE, liveCategories, liveCounts)
        val themed = layout.groups.filter { it.id != GroupId.LIVE_ALL }
        val sets = themed.map { (it.scope as CategoryScope.Only).ids }

        assertEquals("aucune catégorie dans deux groupes", sets.sumOf { it.size }, sets.flatten().toSet().size)
        val maghreb = layout.group(GroupId.LIVE_MAGHREB)!!
        assertEquals(CategoryScope.Only(setOf("1", "2", "3", "4")), maghreb.scope)
        assertEquals("« Tunisia Sport » reste tunisienne, pas dans Sport", setOf("1", "2"), maghreb.priorityCategoryIds)
        assertFalse((layout.group(GroupId.LIVE_SPORT)!!.scope as CategoryScope.Only).ids.contains("2"))
        assertEquals(
            listOf(FilterKey.COUNTRY_TUNISIA, FilterKey.COUNTRY_ALGERIA, FilterKey.COUNTRY_MOROCCO),
            maghreb.optionsOf(FilterDimension.COUNTRY).map { it.key },
        )
        assertEquals(setOf("1", "2"), maghreb.optionsOf(FilterDimension.COUNTRY).first().categoryIds)
        assertEquals(10 + 11 + 12 + 13, maghreb.itemCount)
    }

    @Test
    fun `beIN, sport, documentaries and kids get filters only when they are reliable and useful`() {
        val layout = layout(ContentType.LIVE, liveCategories, liveCounts)

        val bein = layout.group(GroupId.LIVE_BEIN)!!
        assertEquals(CategoryScope.Only(setOf("5", "6")), bein.scope)
        assertEquals("deux langues : filtre de langue", listOf(FilterKey.LANG_FRENCH, FilterKey.LANG_ARABIC), bein.filters.map { it.key })
        assertTrue("aucun filtre de qualité : un libellé HD/4K n'est pas une preuve", bein.filters.none { it.key?.id?.contains("quality") == true })

        val sport = layout.group(GroupId.LIVE_SPORT)!!
        assertEquals(CategoryScope.Only(setOf("7", "8", "9")), sport.scope)
        assertEquals(listOf(FilterKey.COMPETITION_WORLD_CUP, FilterKey.COMPETITION_CHAMPIONS), sport.optionsOf(FilterDimension.COMPETITION).map { it.key })

        val docKids = layout.group(GroupId.LIVE_DOC_KIDS)!!
        assertEquals(listOf(FilterKey.THEME_DOCUMENTARY, FilterKey.THEME_KIDS), docKids.filters.map { it.key })
        assertEquals(setOf("12"), docKids.filters.first().categoryIds)

        assertTrue("une seule langue : pas de filtre", layout.group(GroupId.LIVE_ENTERTAINMENT)!!.filters.isEmpty())
        assertTrue(layout.group(GroupId.LIVE_NEWS)!!.filters.isEmpty())
    }

    @Test
    fun `empty groups are hidden and a lone group covering everything is not duplicated`() {
        val onlyNews = layout(ContentType.LIVE, cats("1" to "NEWS | Actualités", "2" to "Autres"), mapOf("1" to 5, "2" to 0))
        assertEquals("seule « Toutes » : le groupe Actualités reprendrait tout le catalogue", listOf(GroupId.LIVE_ALL), onlyNews.groups.map { it.id })

        val mixed = layout(ContentType.LIVE, cats("1" to "NEWS | Actualités", "2" to "Radio"), mapOf("1" to 5, "2" to 3))
        assertEquals(listOf(GroupId.LIVE_NEWS, GroupId.LIVE_ALL), mixed.groups.map { it.id })

        assertTrue(layout(ContentType.LIVE, liveCategories, emptyMap()).groups.isEmpty())
        val docOnly = layout(ContentType.LIVE, cats("1" to "Documentaires", "2" to "Radio"), mapOf("1" to 2, "2" to 3)).group(GroupId.LIVE_DOC_KIDS)!!
        assertTrue("un seul thème : pas de filtre de thème", docOnly.filters.isEmpty())
    }

    @Test
    fun `replay follows the Maghreb with only the server categories announcing catch up, tunisian first`() {
        // Chaînes qui annoncent un rattrapage : « Tunisia Sport » (2), « TUNISIE » (1), beIN FR (5) ; sans catégorie et vide ignorées.
        val catchUp: Map<String?, Int> = mapOf("2" to 3, "1" to 4, "5" to 6, "15" to 2, null to 1, "99" to 5)
        val layout = CatalogLayoutBuilder.build(ContentType.LIVE, liveCategories, liveCounts, catchUpCounts = catchUp)

        assertEquals(
            listOf(
                GroupId.LIVE_MAGHREB, GroupId.LIVE_REPLAY, GroupId.LIVE_BEIN, GroupId.LIVE_SPORT, GroupId.LIVE_NEWS,
                GroupId.LIVE_ENTERTAINMENT, GroupId.LIVE_DOC_KIDS, GroupId.LIVE_ALL,
            ),
            layout.groups.map { it.id },
        )
        val replay = layout.group(GroupId.LIVE_REPLAY)!!
        assertTrue(replay.catchUpOnly)
        assertEquals(CategoryScope.Only(setOf("1", "2", "5")), replay.scope)
        assertEquals(4 + 3 + 6, replay.itemCount)
        assertEquals(setOf("1", "2"), replay.priorityCategoryIds)
        assertEquals(
            "sous-catégories : noms du serveur, dans son ordre, effectifs des chaînes avec rattrapage",
            listOf(Triple("category:1", "TUNISIE | Nationales", 4), Triple("category:2", "Tunisia Sport", 3), Triple("category:5", "BEIN SPORTS FR", 6)),
            replay.optionsOf(FilterDimension.CATEGORY).map { Triple(it.id, it.categoryName, it.itemCount) },
        )
        assertTrue("les autres groupes ne filtrent pas le rattrapage", layout.groups.filter { it.id != GroupId.LIVE_REPLAY }.none { it.catchUpOnly })
    }

    @Test
    fun `replay needs announced catch up, sits before all channels without Maghreb and never duplicates all channels`() {
        assertNull(CatalogLayoutBuilder.build(ContentType.LIVE, liveCategories, liveCounts).group(GroupId.LIVE_REPLAY))

        val categories = cats("1" to "NEWS | Actualités", "2" to "Cinéma FR", "3" to "Radio")
        val counts: Map<String?, Int> = mapOf("1" to 5, "2" to 4, "3" to 3)
        val oneCategory = CatalogLayoutBuilder.build(ContentType.LIVE, categories, counts, catchUpCounts = mapOf("1" to 2))
        assertEquals(
            listOf(GroupId.LIVE_NEWS, GroupId.LIVE_ENTERTAINMENT, GroupId.LIVE_REPLAY, GroupId.LIVE_ALL),
            oneCategory.groups.map { it.id },
        )
        assertTrue("une seule catégorie : pas de sous-catégorie", oneCategory.group(GroupId.LIVE_REPLAY)!!.filters.isEmpty())

        val everything = CatalogLayoutBuilder.build(ContentType.LIVE, categories, counts, catchUpCounts = counts)
        assertNull("toutes les chaînes ont le rattrapage : doublon de « Toutes les chaînes »", everything.group(GroupId.LIVE_REPLAY))

        val films = CatalogLayoutBuilder.build(ContentType.MOVIE, categories, counts, catchUpCounts = mapOf("1" to 2))
        assertTrue(films.groups.none { it.id == GroupId.LIVE_REPLAY })
    }

    @Test
    fun `the competition mapping follows the D18 event table`() {
        val rules = LiveCategoryRules.DEFAULT
        val expected = listOf(
            "Coupe du monde" to 0, "Ligue des champions" to 1, "Ligue Europa" to 2,
            "Coupe d'Afrique des nations" to 3, "Coupe arabe" to 4, "Jeux olympiques" to 5,
        )
        expected.forEach { (name, index) ->
            val classified = rules.classify(name)
            assertEquals(name, LiveGroup.SPORT_EVENT, classified.group)
            assertEquals(name, index, classified.eventIndex)
        }
    }

    @Test
    fun `no real provider name is needed, identifiers and names stay untouched`() {
        val layout = layout(ContentType.MOVIE, movieCategories, movieCounts)
        val names = layout.groups.flatMap { g -> g.filters.mapNotNull { it.categoryName } }
        assertTrue(names.all { name -> movieCategories.any { it.name == name } })
        assertNotNull(layout.group(GroupId.ARABIC_MOVIES))
    }
}

