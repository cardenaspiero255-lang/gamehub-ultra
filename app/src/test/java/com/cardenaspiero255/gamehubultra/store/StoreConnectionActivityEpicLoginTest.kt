package com.cardenaspiero255.gamehubultra.store

import android.net.Uri
import android.os.Looper
import android.webkit.WebView
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StoreConnectionActivityEpicLoginTest {
    @Test
    fun epicAuthBackendOverrideIsRestrictedToDebugAndRejectsBlankValues() {
        assertEquals(
            "https://test.example",
            resolveEpicAuthBackendUrl(
                isDebug = true,
                testOverride = "https://test.example",
                configuredUrl = "https://production.example"
            )
        )
        assertEquals(
            "https://production.example",
            resolveEpicAuthBackendUrl(
                isDebug = false,
                testOverride = "https://test.example",
                configuredUrl = "https://production.example"
            )
        )
        assertEquals(
            "https://production.example",
            resolveEpicAuthBackendUrl(
                isDebug = true,
                testOverride = "   ",
                configuredUrl = "https://production.example"
            )
        )
    }

    @Test
    fun epicLoginLoadsDocumentedAuthorizationEndpointWithRegisteredRedirectAndState() {
        val intent = StoreConnectionActivity.newIntent(
            RuntimeEnvironment.getApplication(),
            GamePlatform.STEAM
        )
        val controller = Robolectric.buildActivity(
            StoreConnectionActivity::class.java,
            intent
        ).create()

        try {
            val activity = controller.get()
            val config = EpicOAuthConfiguration(
                backendUrl = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange",
                clientId = "xyza7891lhxMVYGCON7LgnKZZ8HQGD5H",
                redirectUri = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange"
            )
            val registeredState = AtomicReference<String?>()
            val registered = CountDownLatch(1)
            assertTrue(
                activity.startEpicAuthorization(config) { state ->
                    registeredState.set(state)
                    registered.countDown()
                    true
                }
            )
            assertTrue(registered.await(2, TimeUnit.SECONDS))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val field = StoreConnectionActivity::class.java.getDeclaredField("webView")
                .apply { isAccessible = true }
            val webView = field.get(activity) as WebView
            val loaded = Uri.parse(checkNotNull(Shadows.shadowOf(webView).lastLoadedUrl))

            assertEquals("https", loaded.scheme)
            assertEquals("www.epicgames.com", loaded.host)
            assertEquals("/id/authorize", loaded.path)
            assertEquals(config.clientId, loaded.getQueryParameter("client_id"))
            assertEquals(config.redirectUri, loaded.getQueryParameter("redirect_uri"))
            assertEquals("code", loaded.getQueryParameter("response_type"))
            assertEquals("basic_profile", loaded.getQueryParameter("scope"))
            val state = loaded.getQueryParameter("state")
                ?: error("Epic authorization URL must include OAuth state")
            assertEquals(64, state.length)
            assertTrue(state.all { it in "0123456789abcdef" })
            assertEquals(registeredState.get(), state)
            assertNull(loaded.getQueryParameter("client_secret"))
            assertNull(loaded.getQueryParameter("access_token"))
        } finally {
            controller.destroy()
        }
    }
}
