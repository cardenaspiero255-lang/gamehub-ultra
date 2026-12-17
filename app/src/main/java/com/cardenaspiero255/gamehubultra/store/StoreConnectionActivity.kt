package com.cardenaspiero255.gamehubultra.store

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.cardenaspiero255.gamehubultra.BuildConfig
import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccountsStateRepository
import com.cardenaspiero255.gamehubultra.data.StoreLibraryGame
import com.cardenaspiero255.gamehubultra.data.StoreLibraryStateRepository
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import com.cardenaspiero255.gamehubultra.composition.GameHubProductionComposition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant

class StoreConnectionActivity : ComponentActivity() {
    private val accountsRepository: ConnectedGameAccountsStateRepository by lazy {
        GameHubProductionComposition.connectedAccountsRepository(applicationContext)
    }
    private val storeLibraryRepository: StoreLibraryStateRepository by lazy {
        GameHubProductionComposition.storeLibraryRepository(applicationContext)
    }

    companion object {
        const val EXTRA_PLATFORM = "platform"
        const val EXTRA_EXPECTED_STEAM_ID = "expected_steam_id"
        const val EXTRA_EXPECTED_EPIC_ID = "expected_epic_id"
        private const val POLL_MS = 1800L
        private const val MAX_WAIT_MS = 90_000L

        fun newIntent(
            context: android.content.Context,
            platform: GamePlatform,
            expectedSteamId: String? = null,
            expectedEpicId: String? = null
        ) = android.content.Intent(context, StoreConnectionActivity::class.java).apply {
            putExtra(EXTRA_PLATFORM, platform.name)
            if (platform == GamePlatform.STEAM && expectedSteamId != null) {
                putExtra(EXTRA_EXPECTED_STEAM_ID, expectedSteamId)
            }
            if (platform == GamePlatform.EPIC_GAMES && expectedEpicId != null) {
                putExtra(EXTRA_EXPECTED_EPIC_ID, expectedEpicId)
            }
        }
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private val handler = Handler(Looper.getMainLooper())
    private var finished = false
    private var steamStartedAt = 0L
    private var steamInFlight = false
    private var epicState: String? = null
    private var epicRegisteredRedirectUri: String = BuildConfig.EPIC_OAUTH_REDIRECT_URI
    internal var epicOAuthConfigurationOverride: EpicOAuthConfiguration? = null
    internal var epicStateRegistrar: (String) -> Boolean = { state ->
        EpicOAuthBackendClient(BuildConfig.EPIC_AUTH_BACKEND_URL).registerState(state)
    }
    internal var epicCodeExchanger: (String, String) -> EpicAccountIdentity = { code, state ->
        EpicOAuthBackendClient(BuildConfig.EPIC_AUTH_BACKEND_URL).exchangeCode(code, state)
    }
    internal var epicAccountPersister: suspend (EpicAccountIdentity) -> Unit = { identity ->
        withContext(Dispatchers.IO) {
            accountsRepository.upsert(
                GamePlatform.EPIC_GAMES,
                identity.displayName.ifBlank { "Epic Games" },
                identity.accountId
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val platform = runCatching {
            GamePlatform.valueOf(intent.getStringExtra(EXTRA_PLATFORM).orEmpty())
        }.getOrNull() ?: return finishWithError("Plataforma no válida")

        val root = FrameLayout(this)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = StoreWebViewClient(platform)
        }
        progressBar = ProgressBar(this)
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            progressBar,
            FrameLayout.LayoutParams(72, 72).apply {
                gravity = android.view.Gravity.CENTER
            }
        )
        setContentView(root)

        when (platform) {
            GamePlatform.STEAM -> {
                steamStartedAt = System.currentTimeMillis()
                webView.loadUrl(
                    "https://store.steampowered.com/login/?redir=store.steampowered.com/"
                )
            }
            GamePlatform.EPIC_GAMES -> {
                val config = epicOAuthConfigurationOverride ?: EpicOAuthConfiguration(
                    backendUrl = resolveEpicAuthBackendUrl(
                        isDebug = BuildConfig.DEBUG,
                        testOverride = null,
                        configuredUrl = BuildConfig.EPIC_AUTH_BACKEND_URL
                    ),
                    clientId = BuildConfig.EPIC_OAUTH_CLIENT_ID,
                    redirectUri = BuildConfig.EPIC_OAUTH_REDIRECT_URI
                )
                startEpicAuthorization(config, epicStateRegistrar)
            }
        }
    }

    /**
     * Starts Epic authorization after the Activity's WebView is initialized.
     * Returns false and closes the Activity if this installation has no owned OAuth config.
     */
    internal fun startEpicAuthorization(
        config: EpicOAuthConfiguration,
        registerState: (String) -> Boolean = { state ->
            EpicOAuthBackendClient(BuildConfig.EPIC_AUTH_BACKEND_URL).registerState(state)
        }
    ): Boolean {
        val request = runCatching {
            EpicAuthorizationRequestFactory.create(
                config.backendUrl, config.clientId, config.redirectUri
            )
        }.getOrElse {
            finishWithError(
                "Epic requiere un cliente OAuth, redirect HTTPS registrado y backend seguro"
            )
            return false
        }
        epicState = request.state
        epicRegisteredRedirectUri = config.redirectUri
        progressBar.visibility = android.view.View.VISIBLE
        lifecycleScope.launch {
            runCatching {
                val registered = withContext(Dispatchers.IO) {
                    registerState(request.state)
                }
                check(registered) { "Epic OAuth state registration failed" }
                if (!isFinishing) webView.loadUrl(request.authorizationUrl)
            }.onFailure {
                finishWithError("Epic no pudo iniciar una sesión OAuth segura")
            }
        }
        return true
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    /** Installs the Epic callback boundary on an already-created WebView for Robolectric tests. */
    internal fun installEpicWebViewClientForTesting() {
        webView.webViewClient = StoreWebViewClient(GamePlatform.EPIC_GAMES)
    }

    internal fun handleEpicRedirectForTesting(
        uri: Uri,
        state: String,
        registeredRedirect: String = BuildConfig.EPIC_OAUTH_REDIRECT_URI
    ) {
        epicState = state
        epicRegisteredRedirectUri = registeredRedirect
        handleEpicRedirect(uri)
    }

    private inner class StoreWebViewClient(
        private val platform: GamePlatform
    ) : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            if (platform == GamePlatform.EPIC_GAMES &&
                EpicIntegrationPolicy.matchesRegisteredRedirect(
                    request.url.toString(), epicRegisteredRedirectUri
                )
            ) {
                handleEpicRedirect(request.url)
                return true
            }
            return false
        }

        override fun onPageFinished(view: WebView, url: String) {
            progressBar.visibility = android.view.View.GONE
            when (platform) {
                GamePlatform.STEAM -> scheduleSteamSync()
                GamePlatform.EPIC_GAMES -> handleEpicRedirect(Uri.parse(url))
            }
        }
    }

    private fun scheduleSteamSync() {
        if (finished || steamInFlight) return
        if (System.currentTimeMillis() - steamStartedAt > MAX_WAIT_MS) {
            return finishWithError("No se pudo detectar la sesión de Steam")
        }
        handler.postDelayed({
            if (finished || steamInFlight) return@postDelayed
            steamInFlight = true
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    SteamStoreClient.readAuthenticatedLibrary()
                }
                steamInFlight = false
                result.fold(
                    onSuccess = { syncSteam(it) },
                    onFailure = { scheduleSteamSync() }
                )
            }
        }, POLL_MS)
    }

    internal suspend fun syncSteam(result: SteamSyncResult) {
        if (finished) return
        // A WebView session can outlive the account selected for a SYNC action.
        // Reject mismatches before changing any persisted account or game cache.
        val authorization = SteamMultiAccountSyncGuard.authorize(
            intent.getStringExtra(EXTRA_EXPECTED_STEAM_ID),
            result.steamId
        )
        when (authorization) {
            SteamSyncAuthorization.INVALID_SESSION ->
                return finishWithError("La identidad de la sesión Steam no se pudo verificar")
            SteamSyncAuthorization.UNVERIFIABLE_TARGET ->
                return finishWithError(
                    "Esta cuenta no tiene un SteamID64 verificable. Vuelve a conectar Steam"
                )
            SteamSyncAuthorization.ACCOUNT_MISMATCH ->
                return finishWithError(
                    "La sesión Steam pertenece a otra cuenta. Inicia sesión con la seleccionada"
                )
            SteamSyncAuthorization.NEW_CONNECTION,
            SteamSyncAuthorization.MATCHED_ACCOUNT -> Unit
        }
        val account = accountsRepository.upsert(
            GamePlatform.STEAM,
            result.displayName.ifBlank { "Steam" },
            result.steamId
        )
        val games = result.games.map {
            StoreLibraryGame(
                id = "steam:" + account.id + ":" + it.appId,
                accountId = account.id,
                platform = GamePlatform.STEAM,
                title = it.title,
                platformGameId = it.appId.toString(),
                artworkUrl = it.artworkUrl
            )
        }
        storeLibraryRepository.replaceForAccount(account.id, games)
        finishSuccess("Steam conectado · " + games.size + " juegos sincronizados")
    }

    private fun handleEpicRedirect(uri: Uri) {
        if (finished) return
        val callback = uri.toString()

        // Surface provider cancellation only for the exact registered callback and
        // the state generated by this authorization attempt. Ignore forged or
        // ambiguous callbacks without terminating the active login flow.
        if (EpicIntegrationPolicy.isAuthorizationError(
                callback, epicState, epicRegisteredRedirectUri
            )
        ) {
            finishWithError("Epic canceló o rechazó la autorización")
            return
        }

        // OAuth only: reject cross-origin, mismatched state and body-scraped codes.
        val code = EpicIntegrationPolicy.authorizationCode(
            callback, epicState, epicRegisteredRedirectUri
        ) ?: return
        authenticateEpic(code)
    }

    private fun authenticateEpic(code: String) {
        if (finished) return
        finished = true
        progressBar.visibility = android.view.View.VISIBLE
        lifecycleScope.launch {
            runCatching {
                val identity = withContext(Dispatchers.IO) {
                    epicCodeExchanger(code, epicState.orEmpty())
                }
                val authorization = EpicIntegrationPolicy.authorizeAccount(
                    intent.getStringExtra(EXTRA_EXPECTED_EPIC_ID),
                    identity.accountId
                )
                require(
                    authorization == EpicAccountAuthorization.NEW_CONNECTION ||
                        authorization == EpicAccountAuthorization.MATCHED_ACCOUNT
                ) { "Epic account identity could not be verified" }
                epicAccountPersister(identity)
                finishSuccess(
                    "Epic Games conectado · cuenta verificada. La biblioteca completa requiere acceso Ecom autorizado."
                )
            }.onFailure {
                finished = false
                finishWithError(
                    "Epic no pudo verificar o sincronizar esta cuenta; la caché anterior se conserva"
                )
            }
        }
    }

    private fun finishSuccess(message: String) {
        if (isFinishing) return
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setResult(Activity.RESULT_OK)
        finish()
    }

    private fun finishWithError(message: String) {
        if (isFinishing) return
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setResult(Activity.RESULT_CANCELED)
        finish()
    }
}

internal data class SteamGameResult(
    val appId: Int,
    val title: String,
    val artworkUrl: String
)

internal data class SteamSyncResult(
    val steamId: String,
    val displayName: String,
    val games: List<SteamGameResult>
)

internal data class EpicAccountIdentity(
    val accountId: String,
    val displayName: String
)

private fun HttpURLConnection.readBody(): String {
    val stream = if (responseCode in 200..299) inputStream else errorStream
    return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
}

private object SteamStoreClient {
    fun readAuthenticatedLibrary(): Result<SteamSyncResult> = runCatching {
        val cookies = CookieManager.getInstance()
        val storeCookies = cookies.getCookie("https://store.steampowered.com").orEmpty()
        val communityCookies = cookies.getCookie("https://steamcommunity.com").orEmpty()
        check(
            storeCookies.contains("steamLoginSecure=") ||
                communityCookies.contains("steamLoginSecure=")
        ) { "Steam todavía no está autenticado" }

        val profile = openGet(
            "https://steamcommunity.com/my/",
            communityCookies
        )
        val html = profile.readBody()
        val finalUrl = profile.url?.toString().orEmpty()
        val steamId =
            Regex("/profiles/(\\d{17})").find(finalUrl)?.groupValues?.get(1)
                ?: Regex("steamid\\D+(\\d{17})", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)
        check(!steamId.isNullOrBlank()) { "No se pudo obtener el SteamID64" }

        val displayName = Regex(
            """<title>\s*(.*?)\s*-\s*Steam Community\s*</title>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html)?.groupValues?.get(1).orEmpty()
            .replace(Regex("<[^>]+>"), "")
            .trim()

        val userData = JSONObject(
            openGet(
                "https://store.steampowered.com/dynamicstore/userdata/?t=" +
                    System.currentTimeMillis(),
                storeCookies
            ).readBody()
        )
        val owned = userData.optJSONArray("rgOwnedApps") ?: JSONArray()
        val appIds = (0 until owned.length())
            .mapNotNull { owned.optInt(it, -1).takeIf { id -> id > 0 } }
            .distinct()

        val games = buildList {
            appIds.chunked(50).forEach { batch ->
                val details = JSONObject(
                    openGet(
                        "https://store.steampowered.com/api/appdetails?appids=" +
                            batch.joinToString(",") +
                            "&cc=CL&l=spanish",
                        ""
                    ).readBody()
                )
                batch.forEach { appId ->
                    val row = details.optJSONObject(appId.toString())
                        ?: return@forEach
                    if (!row.optBoolean("success")) return@forEach
                    val data = row.optJSONObject("data") ?: return@forEach
                    val type = data.optString("type")
                    if (type.isNotBlank() && type != "game") return@forEach
                    val title = data.optString("name").trim()
                    if (title.isBlank()) return@forEach
                    add(
                        SteamGameResult(
                            appId = appId,
                            title = title,
                            artworkUrl = data.optString("header_image")
                        )
                    )
                }
            }
        }

        SteamSyncResult(steamId, displayName, games)
    }

    private fun openGet(url: String, cookies: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            if (cookies.isNotBlank()) setRequestProperty("Cookie", cookies)
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/140 Mobile Safari/537.36"
            )
        }
}

internal class EpicOAuthBackendClient(
    private val configuredBackendUrl: String,
    private val connectionFactory: (URL) -> HttpURLConnection = { url ->
        url.openConnection() as HttpURLConnection
    },
    private val publishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY
) {
    fun registerState(state: String): Boolean {
        val backendUrl = EpicAuthSecurity.requireSecureBackendUrl(configuredBackendUrl)
        val result = postJson(
            backendUrl,
            JSONObject().put("action", "begin").put("state", state)
        )
        return result.optBoolean("state_accepted")
    }

    fun exchangeCode(code: String, state: String): EpicAccountIdentity {
        val backendUrl = EpicAuthSecurity.requireSecureBackendUrl(configuredBackendUrl)
        val json = postJson(
            backendUrl,
            JSONObject()
                .put("action", "exchange")
                .put("code", code)
                .put("state", state)
        )
        val accountId = json.getString("account_id")
        val displayName = json.optString("displayName").ifBlank { "Epic Games" }
        require(
            EpicIntegrationPolicy.authorizeAccount(null, accountId) ==
                EpicAccountAuthorization.NEW_CONNECTION
        ) {
            "Epic backend returned an invalid account identifier"
        }
        return EpicAccountIdentity(accountId, displayName)
    }

    private fun postJson(url: String, body: JSONObject): JSONObject {
        val connection = connectionFactory(URL(url)).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("apikey", publishableKey)
        }
        connection.outputStream.use {
            it.write(body.toString().toByteArray(Charsets.UTF_8))
        }
        return readJson(connection)
    }

    private fun readJson(connection: HttpURLConnection): JSONObject {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) error("Epic backend HTTP " + code)
        return JSONObject(text)
    }
}
