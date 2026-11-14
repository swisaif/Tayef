package fr.swisaif.tayef.ui.login

import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.DevSource
import fr.swisaif.tayef.data.SessionStore
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pré-remplissage de la connexion par la source de test locale (build debug) : lue une seule fois, jamais d'écrasement
 * d'une saisie, jamais de connexion ni de sauvegarde automatique. Valeurs exclusivement fictives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginViewModelPrefillTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val server = FakeXtreamServer()
    private val dev = DevSource("https://example.invalid", "fixture_user", "fixture_password_not_real")

    private val viewModels = ViewModelTracker()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        viewModels.closeAll()
        Dispatchers.resetMain()
    }

    private fun viewModel(prefill: suspend () -> DevSource?): LoginViewModel {
        val repository = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), FakeClock())
        val session = SessionStore(ApplicationProvider.getApplicationContext(), json)
        return viewModels.track(LoginViewModel(repository, session, prefill))
    }

    @Test
    fun `the three fields are pre-filled once and the button is flagged for focus`() = runTest {
        val vm = viewModel { dev }

        val state = vm.state.value
        assertEquals(dev.server, state.server)
        assertEquals(dev.username, state.username)
        assertEquals(dev.password, state.password)
        assertTrue(state.prefilled)
    }

    @Test
    fun `nothing is connected nor saved by the pre-fill`() = runTest {
        val vm = viewModel { dev }

        val state = vm.state.value
        assertFalse(state.loading)
        assertFalse(state.success)
        assertEquals(null, state.error)
        assertTrue("aucune requête réseau", server.requests.isEmpty())
    }

    @Test
    fun `without a test source the form stays empty`() = runTest {
        val state = viewModel { null }.state.value

        assertEquals("", state.server)
        assertEquals("", state.username)
        assertEquals("", state.password)
        assertFalse(state.prefilled)
    }

    @Test
    fun `a failing pre-fill is ignored`() = runTest {
        val state = viewModel { error("lecture impossible") }.state.value

        assertEquals("", state.server)
        assertFalse(state.prefilled)
    }

    @Test
    fun `typing before the pre-fill arrives is never overwritten`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = viewModel {
            gate.await()
            dev
        }

        vm.onServerChange("http://saisie.invalid")
        gate.complete(Unit)

        val state = vm.state.value
        assertEquals("http://saisie.invalid", state.server)
        assertEquals(dev.username, state.username)
        assertEquals(dev.password, state.password)
        assertFalse("pré-remplissage partiel : le focus reste où il est", state.prefilled)
    }

    @Test
    fun `the pre-filled values are never part of the text representation`() {
        assertFalse(dev.toString().contains(dev.username))
        assertFalse(dev.toString().contains(dev.password))
        assertFalse(dev.toString().contains("example.invalid"))
    }
}

