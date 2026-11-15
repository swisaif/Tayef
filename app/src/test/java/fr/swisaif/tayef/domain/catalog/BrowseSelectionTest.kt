package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sélection (groupe, filtres, sous-ensemble) et requête qui en découle : transitions pures, catégories fictives. */
class BrowseSelectionTest {

    private fun cats(vararg p: Pair<String, String>) = p.map { Category(it.first, it.second) }

    private val seriesLayout = CatalogLayoutBuilder.build(
        ContentType.SERIES,
        cats("1" to "NETFLIX | EN", "2" to "FR | Séries", "3" to "Apple TV+ | EN"),
        mapOf("1" to 5, "2" to 6, "3" to 7),
    )
    private val movieLayout = CatalogLayoutBuilder.build(
        ContentType.MOVIE,
        cats("1" to "AR | Action", "2" to "Comédie", "3" to "Drame"),
        mapOf("1" to 4, "2" to 5, "3" to 6),
    )
    private val liveLayout = CatalogLayoutBuilder.build(
        ContentType.LIVE,
        cats("1" to "TUNISIE | Nationales", "2" to "ALGÉRIE", "3" to "NEWS | Actualités", "4" to "Radio"),
        mapOf("1" to 3, "2" to 4, "3" to 5, "4" to 6),
    )
    private val all = mapOf(ContentType.SERIES to seriesLayout, ContentType.MOVIE to movieLayout, ContentType.LIVE to liveLayout)

    private val netflix get() = seriesLayout.group(GroupId.SERIES)!!.filters.first { it.key == FilterKey.PLATFORM_NETFLIX }
    private val english get() = seriesLayout.group(GroupId.SERIES)!!.filters.first { it.key == FilterKey.LANG_ENGLISH }
    private val apple get() = seriesLayout.group(GroupId.SERIES)!!.filters.first { it.key == FilterKey.PLATFORM_APPLE }

    // ------------------------------------------------------------- Sélection

    @Test
    fun `choosing an option twice removes it and one value per dimension is kept`() {
        val chosen = BrowseSelection(GroupId.SERIES).toggle(netflix)
        assertEquals(mapOf(FilterDimension.PLATFORM to netflix.id), chosen.options)
        assertEquals("autre plateforme : remplace la première", mapOf(FilterDimension.PLATFORM to apple.id), chosen.toggle(apple).options)
        assertTrue("langue et plateforme coexistent", chosen.toggle(english).options.keys == setOf(FilterDimension.PLATFORM, FilterDimension.LANGUAGE))
        assertTrue(chosen.toggle(netflix).options.isEmpty())
        assertEquals(1, chosen.activeCount)
    }

    @Test
    fun `changing group clears the filters but keeps the personal subset`() {
        val selection = BrowseSelection(GroupId.SERIES, mapOf(FilterDimension.PLATFORM to netflix.id), Subset.FAVORITES)
        val moved = selection.withGroup(GroupId.ARABIC_MOVIES)

        assertEquals(GroupId.ARABIC_MOVIES, moved.group)
        assertTrue(moved.options.isEmpty())
        assertEquals(Subset.FAVORITES, moved.subset)
        assertSame("même groupe : rien ne change", selection, selection.withGroup(GroupId.SERIES))
    }

    @Test
    fun `reset keeps the group, and the subset toggles back to all`() {
        val selection = BrowseSelection(GroupId.SERIES).toggle(netflix).withSubset(Subset.FAVORITES)
        assertEquals(2, selection.activeCount)

        val reset = selection.reset()
        assertEquals(BrowseSelection(group = GroupId.SERIES), reset)
        assertEquals(0, reset.activeCount)
        assertEquals(Subset.ALL, selection.withSubset(Subset.FAVORITES).subset)
        assertEquals(Subset.RECENT, selection.withSubset(Subset.RECENT).subset)
    }

    @Test
    fun `an option that no longer exists after a refresh is dropped, never a ghost filter`() {
        val spec = seriesLayout.group(GroupId.SERIES)!!
        val selection = BrowseSelection(GroupId.SERIES, mapOf(FilterDimension.PLATFORM to "platform:gone", FilterDimension.LANGUAGE to english.id))

        assertEquals(mapOf(FilterDimension.LANGUAGE to english.id), selection.pruned(spec).options)
        assertTrue(selection.pruned(null).options.isEmpty())
        val valid = selection.copy(options = mapOf(FilterDimension.LANGUAGE to english.id))
        assertSame("rien à retirer : même instance", valid, valid.pruned(spec))
    }

    // ------------------------------------------------------------ Raccourcis

    @Test
    fun `series and films have their own shortcuts, never mixed`() {
        val series = BrowseQueries.shortcuts(BrowseFamily.SERIES, all)
        val movies = BrowseQueries.shortcuts(BrowseFamily.MOVIES, all)

        // Ordre exact du ticket #5 (« Séries arabes » et « Anime » masqués faute de catégorie correspondante, vérifié par
        // Copilot sur le poste du propriétaire), et aucun groupe de films dans SÉRIES (ticket #24).
        assertEquals(
            listOf(GroupId.SERIES, GroupId.SERIES_ENGLISH, GroupId.SERIES_NETFLIX, GroupId.SERIES_APPLE, GroupId.SERIES_OTHER),
            series.map { it.id },
        )
        assertEquals("ordre exact du ticket #6", listOf(GroupId.MOVIES_LATEST, GroupId.ARABIC_MOVIES, GroupId.OTHER_MOVIES), movies.map { it.id })
        assertTrue((series + movies).all { it.spec != null })
    }

    @Test
    fun `shortcuts of a section not yet known stay proposed, empty groups of a known one are hidden`() {
        val unknownSeries = BrowseQueries.shortcuts(BrowseFamily.SERIES, emptyMap())
        val unknownMovies = BrowseQueries.shortcuts(BrowseFamily.MOVIES, emptyMap())
        assertEquals(listOf(GroupId.SERIES), unknownSeries.map { it.id })
        assertEquals(listOf(GroupId.MOVIES_LATEST), unknownMovies.map { it.id })
        assertTrue((unknownSeries + unknownMovies).all { it.spec == null })

        val noArabic = CatalogLayoutBuilder.build(ContentType.MOVIE, cats("1" to "Comédie"), mapOf("1" to 3))
        val partial = BrowseQueries.shortcuts(BrowseFamily.MOVIES, mapOf(ContentType.MOVIE to noArabic))
        assertEquals("films connus sans catégorie reconnue : seuls les Derniers films (aucun groupe vide ni redondant)", listOf(GroupId.MOVIES_LATEST), partial.map { it.id })

        val emptySeries = CatalogLayoutBuilder.build(ContentType.SERIES, emptyList(), emptyMap())
        assertTrue(BrowseQueries.shortcuts(BrowseFamily.SERIES, all + (ContentType.SERIES to emptySeries)).isEmpty())
    }

    @Test
    fun `live shortcuts are the computed groups`() {
        assertEquals(liveLayout.groups.map { it.id }, BrowseQueries.shortcuts(BrowseFamily.LIVE, all).map { it.id })
        assertTrue(BrowseQueries.shortcuts(BrowseFamily.LIVE, emptyMap()).isEmpty())
    }

    @Test
    fun `the home tile preselects the matching shortcut`() {
        val series = BrowseQueries.shortcuts(BrowseFamily.SERIES, all)
        val movies = BrowseQueries.shortcuts(BrowseFamily.MOVIES, all)
        assertEquals(GroupId.SERIES, BrowseQueries.initialGroup(ContentType.SERIES, null, series))
        assertEquals(GroupId.MOVIES_LATEST, BrowseQueries.initialGroup(ContentType.MOVIE, null, movies))
        assertEquals("un groupe demandé et existant prime", GroupId.OTHER_MOVIES, BrowseQueries.initialGroup(ContentType.MOVIE, GroupId.OTHER_MOVIES, movies))

        val noArabic = BrowseQueries.shortcuts(BrowseFamily.MOVIES, mapOf(ContentType.MOVIE to CatalogLayoutBuilder.build(ContentType.MOVIE, cats("1" to "Comédie"), mapOf("1" to 3))))
        assertEquals("sans films arabes : Derniers films", GroupId.MOVIES_LATEST, BrowseQueries.initialGroup(ContentType.MOVIE, GroupId.ARABIC_MOVIES, noArabic))

        val live = BrowseQueries.shortcuts(BrowseFamily.LIVE, all)
        assertEquals(live.first().id, BrowseQueries.initialGroup(ContentType.LIVE, null, live))
        assertNull(BrowseQueries.initialGroup(ContentType.LIVE, null, emptyList()))
    }

    // -------------------------------------------------------------- Requête

    @Test
    fun `the query combines group, filters, subset and order without any in-memory filtering`() {
        val spec = seriesLayout.group(GroupId.SERIES)!!
        val selection = BrowseSelection(GroupId.SERIES).toggle(english).toggle(netflix)

        val q = BrowseQueries.query("src", selection, spec, subsetIds = emptySet())!!
        assertEquals(ContentType.SERIES, q.type)
        assertEquals(CategoryScope.Only(setOf("1")), q.categories)
        assertNull("sans sous-ensemble : aucune restriction d'identifiants", q.ids)
        assertEquals(ItemOrder.RECENT, q.order)
        assertEquals("", q.text)

        val favorites = BrowseQueries.query("src", selection.withSubset(Subset.FAVORITES), spec, subsetIds = setOf("9"))!!
        assertEquals(setOf("9"), favorites.ids)
        assertEquals("aucun favori : aucun résultat, pas tout le catalogue", emptySet<String>(), BrowseQueries.query("src", BrowseSelection(GroupId.SERIES, subset = Subset.FAVORITES), spec, emptySet())!!.ids)
        assertNull(BrowseQueries.query("src", selection, null, emptySet()))
    }

    @Test
    fun `live queries collapse variants, keep the server order and list tunisian channels first`() {
        val maghreb = liveLayout.group(GroupId.LIVE_MAGHREB)!!
        val q = BrowseQueries.query("src", BrowseSelection(GroupId.LIVE_MAGHREB), maghreb, emptySet())!!

        assertTrue(q.collapseVariants)
        assertEquals(ItemOrder.SOURCE, q.order)
        assertEquals(setOf("1"), q.priorityCategoryIds)
        assertEquals(CategoryScope.Only(setOf("1", "2")), q.categories)

        val algeria = maghreb.filters.first { it.key == FilterKey.COUNTRY_ALGERIA }
        val filtered = BrowseQueries.query("src", BrowseSelection(GroupId.LIVE_MAGHREB).toggle(algeria), maghreb, emptySet())!!
        assertEquals(CategoryScope.Only(setOf("2")), filtered.categories)
        assertTrue("un pays choisi : plus de passe-droit", filtered.priorityCategoryIds.isEmpty())

        val everything = BrowseQueries.query("src", BrowseSelection(GroupId.LIVE_ALL), liveLayout.group(GroupId.LIVE_ALL)!!, emptySet())!!
        assertEquals("toutes les chaînes, non classées comprises", CategoryScope.All, everything.categories)
    }

    @Test
    fun `other films keep every uncategorised content reachable`() {
        val other = movieLayout.group(GroupId.OTHER_MOVIES)!!
        val q = BrowseQueries.query("src", BrowseSelection(GroupId.OTHER_MOVIES), other, emptySet())!!

        assertEquals(CategoryScope.AllExcept(setOf("1")), q.categories)
        assertTrue(q.categories.accepts(null))
        assertTrue(q.categories.accepts("unknown"))
    }

    @Test
    fun `the families map the content types`() {
        assertEquals(BrowseFamily.LIVE, BrowseFamily.of(ContentType.LIVE))
        assertEquals(BrowseFamily.MOVIES, BrowseFamily.of(ContentType.MOVIE))
        assertEquals(BrowseFamily.SERIES, BrowseFamily.of(ContentType.SERIES))
    }

    // ------------------------------------------------------- Ordre de la source (ticket #93)

    @Test
    fun `films and series offer the source order, never live nor the top rated group`() {
        val rated = CatalogLayoutBuilder.build(
            ContentType.MOVIE, cats("1" to "AR | Action", "2" to "Comédie"), mapOf("1" to 4, "2" to 5), ratedCount = 3,
        )
        assertTrue(BrowseQueries.offersOrderChoice(movieLayout.group(GroupId.MOVIES_LATEST)))
        assertTrue(BrowseQueries.offersOrderChoice(seriesLayout.group(GroupId.SERIES)))
        assertEquals(false, BrowseQueries.offersOrderChoice(rated.group(GroupId.MOVIES_TOP_RATED)))
        assertEquals(false, BrowseQueries.offersOrderChoice(liveLayout.groups.first()))
        assertEquals(false, BrowseQueries.offersOrderChoice(null))
    }

    @Test
    fun `the chosen source order reaches the query, recent stays the default`() {
        val latest = movieLayout.group(GroupId.MOVIES_LATEST)
        val selection = BrowseSelection(group = GroupId.MOVIES_LATEST)

        assertNull(BrowseQueries.chosenOrder(latest, sourceOrder = false))
        assertEquals(ItemOrder.RECENT, BrowseQueries.query("src", selection, latest, emptySet(), BrowseQueries.chosenOrder(latest, false))!!.order)
        assertEquals(ItemOrder.SOURCE, BrowseQueries.query("src", selection, latest, emptySet(), BrowseQueries.chosenOrder(latest, true))!!.order)
        val rated = CatalogLayoutBuilder.build(ContentType.MOVIE, cats("1" to "Comédie"), mapOf("1" to 4), ratedCount = 2).group(GroupId.MOVIES_TOP_RATED)
        assertNull("« Les mieux notés » garde son ordre", BrowseQueries.chosenOrder(rated, sourceOrder = true))
    }
}
