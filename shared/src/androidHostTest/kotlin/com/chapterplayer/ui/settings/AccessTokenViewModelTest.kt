package com.chapterplayer.ui.settings

import app.tinkerspark.accessgate.AccessGateException
import app.tinkerspark.accessgate.GateAnswer
import app.tinkerspark.accessgate.originOf
import com.chapterplayer.data.auth.AbsLibraryInfo
import com.chapterplayer.data.auth.AbsSignInPort
import com.chapterplayer.data.auth.AbsSignInResult
import com.chapterplayer.data.auth.JellyfinSignInPort
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.installApiDefaults
import com.chapterplayer.data.remote.plex.PlexClientIdentifier
import com.chapterplayer.data.remote.plex.PlexTvApiService
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.security.AccessTokenStore
import com.chapterplayer.data.security.CredentialStore
import com.chapterplayer.data.sync.NoServerStatusStore
import com.chapterplayer.data.sync.PlexConnectionProbe
import com.chapterplayer.data.sync.ServerStatusRecord
import com.chapterplayer.data.sync.ServerStatusStore
import com.chapterplayer.data.sync.StoredCandidate
import com.chapterplayer.domain.plex.ConnectionProblem
import com.chapterplayer.domain.plex.PlexCandidate
import com.chapterplayer.domain.plex.PlexConnectionKind
import com.chapterplayer.domain.plex.ProblemKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ADDRESS = "https://books.example.com"

@OptIn(ExperimentalCoroutinesApi::class)
class AccessTokenViewModelTest {

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val origin = originOf(ADDRESS)!!

    private class Credentials : CredentialStore {
        val values = mutableMapOf<String, String>()
        override suspend fun get(serverId: String) = values[serverId]
        override suspend fun put(serverId: String, token: String) { values[serverId] = token }
        override suspend fun remove(serverId: String) { values.remove(serverId) }
    }

    private val store = AccessTokenStore(Credentials())

    private class Repository(private val stored: ServerConfig? = null) : ServerRepository {
        override fun observeAll(): Flow<List<ServerConfig>> = emptyFlow()
        override suspend fun getById(id: String) = stored
        override suspend fun save(config: ServerConfig) {}
        override suspend fun delete(id: String) {}
        override suspend fun setLibraryEnabled(serverId: String, libraryId: String, enabled: Boolean) {}
    }

    /** Gated until a token for [ADDRESS] that reads "good" is stored. */
    private inner class GatedPort(private val at: String = ADDRESS) : AbsSignInPort {
        override suspend fun withPassword(address: String, username: String, password: String): AbsSignInResult {
            if (store.tokenFor(origin)?.clientSecret != "good") {
                throw AccessGateException(GateAnswer.LOGIN, originOf(at)!!)
            }
            return AbsSignInResult(at, "token", "refresh", listOf(AbsLibraryInfo("lib", "Books", "book")))
        }

        override suspend fun withApiKey(address: String, apiKey: String) = withPassword(address, "", "")
    }

    private fun viewModel(
        port: AbsSignInPort = GatedPort(),
        repo: ServerRepository = Repository(),
        jellyfin: JellyfinSignInPort? = null,
        probe: PlexConnectionProbe? = null,
        statuses: ServerStatusStore = NoServerStatusStore,
    ): ServerSetupViewModel {
        val plex = PlexTvApiService(
            HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }) { installApiDefaults(isDebuggable = false) }
        )
        return ServerSetupViewModel(
            repo, plex, object : PlexClientIdentifier { override val value = "client-1" }, port,
            plexProbe = probe, work = UnconfinedTestDispatcher(), jellyfinSignIn = jellyfin, accessTokens = store, statusStore = statuses,
        )
    }

    private fun ServerSetupViewModel.signIn() {
        onAbsAddressChanged(ADDRESS)
        onAbsUsernameChanged("reader")
        onAbsPasswordChanged("pw-made-up")
        onAbsSignIn()
    }

    private fun ServerSetupViewModel.enter(id: String, secret: String) {
        onAccessClientIdChanged(id)
        onAccessClientSecretChanged(secret)
        onAccessSubmit()
    }

    @Test
    fun `a gated sign in asks for the token and signs in after it`() = runTest {
        val model = viewModel()
        model.signIn()
        assertEquals(origin, assertNotNull(model.uiState.value.accessPrompt).origin)

        model.enter("abc.access", "good")

        assertNull(model.uiState.value.accessPrompt)
        assertEquals(AbsStep.LIBRARIES, model.uiState.value.abs.step)
    }

    @Test
    fun `a refused token keeps the prompt with the refused text`() = runTest {
        val model = viewModel()
        model.signIn()
        model.enter("abc.access", "wrong")
        val prompt = assertNotNull(model.uiState.value.accessPrompt)
        assertEquals(ACCESS_REFUSED_TEXT, prompt.error)
        assertEquals("", prompt.clientSecret)
    }

    @Test
    fun `an incomplete token is said and not stored`() = runTest {
        val model = viewModel()
        model.signIn()
        model.enter("abc.access", "")
        assertEquals(ACCESS_INCOMPLETE_TEXT, model.uiState.value.accessPrompt?.error)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `an http address is told to use https and nothing is stored`() = runTest {
        val model = viewModel(port = GatedPort("http://books.example.com"))
        model.signIn()
        assertEquals(ACCESS_NEEDS_HTTPS_TEXT, model.uiState.value.accessPrompt?.error)
        model.enter("abc.access", "good")
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `an existing server can add and remove a token without signing in again`() = runTest {
        val stored = ServerConfig("s", ServerSource.ABS, "S", "$ADDRESS/abs", "tok")
        val model = viewModel(repo = Repository(stored))
        model.loadServer("s")
        assertFalse(model.uiState.value.accessSaved)

        model.onAccessAdd()
        model.enter("abc.access", "good")
        assertTrue(model.uiState.value.accessSaved)
        assertNotNull(store.tokenFor(origin))

        model.onAccessRemove()
        assertFalse(model.uiState.value.accessSaved)
        assertNull(store.tokenFor(origin))
    }

    @Test
    fun `a gated Plex server asks for the token and probes again`() = runTest {
        var probes = 0
        val probe = object : PlexConnectionProbe {
            override suspend fun probe(uri: String, machineId: String?): ConnectionProblem? {
                probes++
                return if (store.tokenFor(origin) == null) ConnectionProblem(ProblemKind.ACCESS_GATE) else null
            }
        }
        val model = viewModel(probe = probe)
        model.onPlexServerSelected(
            PlexServerOption("Plex", ADDRESS, "plex-token", listOf(PlexCandidate(ADDRESS, PlexConnectionKind.REMOTE)))
        )
        assertEquals(origin, model.uiState.value.accessPrompt?.origin)

        model.enter("abc.access", "good")

        assertNull(model.uiState.value.accessPrompt)
        assertEquals(2, probes)
        assertEquals(ADDRESS, model.uiState.value.baseUrl)
    }

    @Test
    fun `a gated Jellyfin sign in asks for the token`() = runTest {
        val port = object : JellyfinSignInPort {
            override suspend fun withPassword(
                address: String, serverRowId: String, username: String, password: String, expectedServerId: String?,
            ) = throw AccessGateException(GateAnswer.LOGIN, origin)
        }
        val model = viewModel(jellyfin = port)
        model.onSourceChanged(ServerSource.JELLYFIN)
        model.onJellyfinAddressChanged(ADDRESS)
        model.onJellyfinUsernameChanged("reader")
        model.onJellyfinPasswordChanged("pw-made-up")
        model.onJellyfinSignIn()
        assertEquals(origin, model.uiState.value.accessPrompt?.origin)
        assertNull(model.uiState.value.jellyfin.signInError)
    }

    @Test
    fun `a blocked request is said and asks for no token`() = runTest {
        val port = object : AbsSignInPort {
            override suspend fun withPassword(address: String, username: String, password: String) =
                throw AccessGateException(GateAnswer.BLOCKED, origin)

            override suspend fun withApiKey(address: String, apiKey: String) = withPassword(address, "", "")
        }
        val model = viewModel(port = port)
        model.signIn()
        assertNull(model.uiState.value.accessPrompt)
        assertEquals(GateAnswer.BLOCKED.text, model.uiState.value.abs.signInError)
    }

    @Test
    fun `a blocked Plex server asks for no token`() = runTest {
        val probe = PlexConnectionProbe { _, _ -> ConnectionProblem(ProblemKind.ACCESS_BLOCKED) }
        val model = viewModel(probe = probe)
        model.onPlexServerSelected(
            PlexServerOption("Plex", ADDRESS, "plex-token", listOf(PlexCandidate(ADDRESS, PlexConnectionKind.REMOTE)))
        )
        assertNull(model.uiState.value.accessPrompt)
    }

    @Test
    fun `adding a token to a Plex server asks for the address Cloudflare stands in front of`() = runTest {
        val lan = "http://192.0.2.10:32400"
        val direct = "https://192-0-2-10.abc.plex.direct:32400"
        val gated = "https://plex.example.com"
        val statuses = object : ServerStatusStore {
            override val all = emptyFlow<Map<String, ServerStatusRecord>>()
            override suspend fun get(serverId: String) = ServerStatusRecord(
                candidates = listOf(lan, direct, gated).map { StoredCandidate(it, "REMOTE") },
            )
            override suspend fun update(serverId: String, transform: (ServerStatusRecord) -> ServerStatusRecord) {}
            override suspend fun remove(serverId: String) {}
        }
        val probe = PlexConnectionProbe { uri, _ ->
            ConnectionProblem(if (uri == gated) ProblemKind.ACCESS_GATE else ProblemKind.TIMEOUT)
        }
        val stored = ServerConfig("s", ServerSource.PLEX, "S", lan, "tok")
        val model = viewModel(repo = Repository(stored), probe = probe, statuses = statuses)
        model.loadServer("s")

        model.onAccessAdd()
        assertEquals(originOf(gated), model.uiState.value.accessPrompt?.origin)
        model.enter("abc.access", "good")
        assertTrue(model.uiState.value.accessSaved)

        // Reopened, the token is found although the server's address in use is another one.
        model.loadServer("s")
        assertTrue(model.uiState.value.accessSaved)
        model.onAccessRemove()
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `the state never prints the secret`() = runTest {
        val model = viewModel()
        model.signIn()
        model.onAccessClientSecretChanged("very-secret")
        assertFalse("very-secret" in model.uiState.value.toString())
        assertFalse("very-secret" in model.uiState.value.accessPrompt.toString())
    }
}
