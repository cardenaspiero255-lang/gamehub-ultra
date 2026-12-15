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
    private fun awaitMainLooper(
        latch: CountDownLatch,
        timeout: Long,
        unit: TimeUnit
    ): Boolean {
        val deadline = System.nanoTime() + unit.toNanos(timeout)
        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
        while (latch.count > 0 && System.nanoTime() < deadline) {
            mainLooper.idleFor(10, TimeUnit.MILLISECONDS)
            Thread.yield()
        }
        mainLooper.idle()
        return latch.count == 0L
    }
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
        val context = RuntimeEnvironment.getApplication()
        val intent = StoreConnectionActivity.newIntent(context, GamePlatform.EPIC_GAMES)
        val controller = Robolectric.buildActivity(StoreConnectionActivity::class.java, intent)
        val activity = controller.get()
        val config = EpicOAuthConfiguration(
            backendUrl = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange",
            clientId = "xyza7891lhxMVYGCON7LgnKZZ8HQGD5H",
            redirectUri = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange"
        )
        val registeredState = AtomicReference<String?>()
        val registered = CountDownLatch(1)
        activity.epicOAuthConfigurationOverride = config
        activity.epicStateRegistrar = { state ->
            registeredState.set(state)
            registered.countDown()
            true
        }

        try {
            // Exercise the real Epic startup branch without making a backend request.
            controller.create()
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

    @Test
    fun epicPlatformStartupRegistersStateBeforeOpeningAuthorizationPage() {
        val context = RuntimeEnvironment.getApplication()
        val intent = StoreConnectionActivity.newIntent(context, GamePlatform.EPIC_GAMES)
        val controller = Robolectric.buildActivity(StoreConnectionActivity::class.java, intent)
        val activity = controller.get()
        val config = EpicOAuthConfiguration(
            backendUrl = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange",
            clientId = "xyza7891lhxMVYGCON7LgnKZZ8HQGD5H",
            redirectUri = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange"
        )
        val registeredState = AtomicReference<String?>()
        val registered = CountDownLatch(1)
        activity.epicOAuthConfigurationOverride = config
        activity.epicStateRegistrar = { state ->
            registeredState.set(state)
            registered.countDown()
            true
        }

        try {
            controller.create()
            assertTrue(registered.await(2, TimeUnit.SECONDS))
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val field = StoreConnectionActivity::class.java.getDeclaredField("webView")
                .apply { isAccessible = true }
            val webView = field.get(activity) as WebView
            val loaded = Uri.parse(checkNotNull(Shadows.shadowOf(webView).lastLoadedUrl))
            assertEquals("www.epicgames.com", loaded.host)
            assertEquals(registeredState.get(), loaded.getQueryParameter("state"))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun verifiedEpicCallbackPersistsOnlyTheAuthenticatedPublicIdentity() {
        val context = RuntimeEnvironment.getApplication()
        val intent = StoreConnectionActivity.newIntent(context, GamePlatform.STEAM)
        val controller = Robolectric.buildActivity(StoreConnectionActivity::class.java, intent).create()
        val activity = controller.get()
        val accountId = "0123456789abcdef0123456789abcdef"
        val identity = EpicAccountIdentity(accountId, "Verified Epic Player")
        val persisted = AtomicReference<EpicAccountIdentity?>()
        val completed = CountDownLatch(1)
        val state = "a".repeat(64)
        val redirect = "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange"
        activity.epicCodeExchanger = { code, suppliedState ->
            assertEquals("opaque-auth-code", code)
            assertEquals(state, suppliedState)
            identity
        }
        activity.epicAccountPersister = { verified ->
            persisted.set(verified)
            completed.countDown()
        }

        try {
            activity.handleEpicRedirectForTesting(
                Uri.parse("$redirect?state=$state&code=opaque-auth-code"),
                state,
                registeredRedirect = redirect
            )
            assertTrue(awaitMainLooper(completed, 2, TimeUnit.SECONDS))
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(identity, persisted.get())
        } finally {
            controller.destroy()
        }
    }
}
