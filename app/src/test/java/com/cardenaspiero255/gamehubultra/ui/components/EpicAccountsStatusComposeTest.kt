package com.cardenaspiero255.gamehubultra.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.cardenaspiero255.gamehubultra.R
import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccount
import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccountsStateRepository
import com.cardenaspiero255.gamehubultra.data.StoreLibraryGame
import com.cardenaspiero255.gamehubultra.data.StoreLibraryStateRepository
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EpicAccountsStatusComposeTest {
    @get:Rule val composeRule = createComposeRule()
    private var hostActivity: Activity? = null

    private data class RenderedAccount(
        val accounts: ConnectedGameAccountsStateRepository,
        val library: StoreLibraryStateRepository,
        val changeEvents: AtomicInteger
    )

    private fun renderEpicAccount(
        lastSync: Long? = null,
        cached: Boolean = false,
        accountsFlow: Flow<List<ConnectedGameAccount>>? = null,
        context: Context? = null
    ): RenderedAccount {
        val account = ConnectedGameAccount(
            id = "epic-ui-id",
            platform = GamePlatform.EPIC_GAMES,
            displayName = "Epic tester",
            publicId = "0123456789abcdef0123456789abcdef",
            lastSyncedAtMillis = lastSync
        )
        val accounts = Mockito.mock(ConnectedGameAccountsStateRepository::class.java)
        val library = Mockito.mock(StoreLibraryStateRepository::class.java)
        Mockito.`when`(accounts.accountsFlow()).thenReturn(accountsFlow ?: flowOf(listOf(account)))
        Mockito.`when`(accounts.activeAccountIdFlow()).thenReturn(flowOf(account.id))
        val games = if (cached) listOf(
            StoreLibraryGame(
                id = "epic:epic-ui-id:app-1",
                accountId = "epic-ui-id",
                platform = GamePlatform.EPIC_GAMES,
                title = "Epic title",
                platformGameId = "app-1",
                artworkUrl = ""
            )
        ) else emptyList()
        Mockito.`when`(library.getAll()).thenReturn(games)
        val changeEvents = AtomicInteger(0)
        composeRule.setContent {
            hostActivity = LocalActivity.current
            if (context == null) {
                ConnectedAccountsCard(
                    accountsRepository = accounts,
                    storeLibraryRepository = library,
                    onStoreConnectionChanged = { changeEvents.incrementAndGet() }
                )
            } else {
                CompositionLocalProvider(LocalContext provides context) {
                    ConnectedAccountsCard(
                        accountsRepository = accounts,
                        storeLibraryRepository = library,
                        onStoreConnectionChanged = { changeEvents.incrementAndGet() }
                    )
                }
            }
        }
        return RenderedAccount(accounts, library, changeEvents)
    }

    @Test fun selectedEpicAccountSyncLaunchesBoundActivityWithoutLeakingTokens() {
        renderEpicAccount(lastSync = null, cached = false)
        composeRule.onNodeWithText("SYNC").performClick()
        val host = checkNotNull(hostActivity)
        val started = checkNotNull(Shadows.shadowOf(host).nextStartedActivity)
        assertEquals(
            "0123456789abcdef0123456789abcdef",
            started.getStringExtra("expected_epic_id")
        )
        assertEquals(GamePlatform.EPIC_GAMES.name, started.getStringExtra("platform"))
        assertEquals(null, started.getStringExtra("access_token"))
        assertEquals(null, started.getStringExtra("refresh_token"))
    }

    @Test fun removingEpicAccountDeletesItsAccountScopedCacheAndNotifiesConsumers() {
        val rendered = renderEpicAccount(lastSync = 1L, cached = true)
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.onNodeWithText(context.getString(R.string.remove_game)).performClick()
        Mockito.verify(rendered.library, Mockito.never()).removeForAccount("epic-ui-id")
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            rendered.changeEvents.get() == 1
        }
        runBlocking {
            Mockito.verify(rendered.accounts).remove("epic-ui-id")
        }
        Mockito.verify(rendered.library).removeForAccount("epic-ui-id")
        assertEquals(1, rendered.changeEvents.get())
    }

    @Test fun dismissingDeletionConfirmationPreservesAccountAndOfflineCache() {
        val rendered = renderEpicAccount(lastSync = 1L, cached = true)
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.onNodeWithText(context.getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.close)).performClick()
        composeRule.waitForIdle()
        Mockito.verify(rendered.library, Mockito.never()).removeForAccount("epic-ui-id")
        runBlocking {
            Mockito.verify(rendered.accounts, Mockito.never()).remove("epic-ui-id")
        }
        assertEquals(0, rendered.changeEvents.get())
    }

    @Test fun staleEpicAccountOffersExplicitReauthenticationWithoutClaimingSession() {
        renderEpicAccount(lastSync = 1L, cached = true)
        composeRule.onNodeWithText("REAUTENTICAR").assertExists()
        composeRule.onNodeWithText(
            "Epic: caché local antigua; actualización requiere acceso Ecom autorizado."
        ).assertExists()
    }

    @Test fun activatingEpicAccountSelectsOnlyItsOwnIdentifier() {
        val rendered = renderEpicAccount(lastSync = null, cached = false)
        composeRule.onNodeWithText("ACTIVA").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Mockito.mockingDetails(rendered.accounts).invocations.any {
                it.method.name == "setActiveAccount"
            }
        }
        runBlocking {
            Mockito.verify(rendered.accounts).setActiveAccount("epic-ui-id")
        }
    }

    @Test fun noEpicCacheExplainsOfficialEcomAuthorizationRequirement() {
        renderEpicAccount(lastSync = null, cached = false)
        composeRule.onNodeWithText(
            "Epic: cuenta vinculada; biblioteca completa requiere acceso Ecom autorizado."
        ).assertExists()
    }

    @Test fun recentlySyncedEpicCacheShowsUnverifiedNotConnected() {
        renderEpicAccount(lastSync = System.currentTimeMillis(), cached = true)
        composeRule.onNodeWithText(
            "Epic: biblioteca local en caché; sesión no verificada."
        ).assertExists()
    }

    @Test fun oldEpicCacheAsksForFreshLoginWithoutErasingGames() {
        renderEpicAccount(lastSync = 1L, cached = true)
        composeRule.onNodeWithText(
            "Epic: caché local antigua; actualización requiere acceso Ecom autorizado."
        ).assertExists()
    }
    @Test
    fun exportSharesCountsOnlyReportThroughChooser() {
        val captured = AtomicReference<Intent?>()
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val recordingContext = object : ContextWrapper(appContext) {
            override fun startActivity(intent: Intent) {
                captured.set(intent)
            }
        }
        renderEpicAccount(cached = true, context = recordingContext)

        composeRule.onNodeWithText("EXPORTAR INFORME SIN SECRETOS").performClick()
        composeRule.waitUntil(5_000) { captured.get() != null }

        val chooser = captured.get()
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        @Suppress("DEPRECATION")
        val sendIntent = chooser?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_SEND, sendIntent?.action)
        assertEquals("text/plain", sendIntent?.type)
        val report = sendIntent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(report.contains("Epic Games: 1 cuenta, 1 título en caché"))
        assertFalse(report.contains("epic-ui-id"))
        assertFalse(report.contains("TOPSECRET"))
        assertFalse(report.contains("access_token"))
        assertFalse(report.contains("refresh_token"))
    }

    @Test
    fun exportFailureIsShownWhenNoShareActivityExists() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val unavailableShareContext = object : ContextWrapper(appContext) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException("No share activity")
            }
        }
        renderEpicAccount(context = unavailableShareContext)

        composeRule.onNodeWithText("EXPORTAR INFORME SIN SECRETOS").performClick()
        composeRule.onNodeWithText("No se pudo compartir el informe local.").assertExists()
    }

    @Test
    fun disconnectFailureIsShownWhenAccountDisappearsBeforeCachePurge() {
        val accounts = MutableStateFlow(listOf(account()))
        renderEpicAccount(accountsFlow = accounts)

        composeRule.onNodeWithText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").assertExists()
        accounts.value = emptyList()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(
                "No se completó el borrado local. Reintenta la desconexión."
            ).fetchSemanticsNodes().isNotEmpty()
        }
        Mockito.verify(library, Mockito.never()).removeForAccount("epic-1")
    }

    @Test
    fun disconnectFailureIsShownWhenDurableCachePurgeThrows() {
        Mockito.doThrow(IllegalStateException("disk unavailable"))
            .\`when\`(library).removeForAccount("epic-1")
        renderEpicAccount()

        composeRule.onNodeWithText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(
                "No se completó el borrado local. Reintenta la desconexión."
            ).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun cancellationDuringDisconnectIsRethrownWithoutShowingFailure() {
        val attempted = AtomicBoolean(false)
        Mockito.doAnswer {
            attempted.set(true)
            throw CancellationException("cancelled")
        }.\`when\`(library).removeForAccount("epic-1")
        renderEpicAccount()

        composeRule.onNodeWithText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()
        composeRule.waitUntil(5_000) { attempted.get() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(
            "No se completó el borrado local. Reintenta la desconexión."
        ).assertDoesNotExist()
    }

    @Test
    fun exportSharesCountsOnlyReportThroughChooser() {
        val captured = AtomicReference<Intent?>()
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val recordingContext = object : ContextWrapper(appContext) {
            override fun startActivity(intent: Intent) {
                captured.set(intent)
            }
        }
        renderEpicAccount(cached = true, context = recordingContext)

        composeRule.onNodeWithText("EXPORTAR INFORME SIN SECRETOS").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { captured.get() != null }

        val chooser = captured.get()
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        @Suppress("DEPRECATION")
        val sendIntent = chooser?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_SEND, sendIntent?.action)
        assertEquals("text/plain", sendIntent?.type)
        val report = sendIntent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(report.contains("Epic Games: 1 cuenta, 1 título en caché"))
        assertFalse(report.contains("epic-ui-id"))
        assertFalse(report.contains("TOPSECRET"))
        assertFalse(report.contains("access_token"))
        assertFalse(report.contains("refresh_token"))
    }

    @Test
    fun exportFailureIsShownWhenNoShareActivityExists() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val unavailableShareContext = object : ContextWrapper(appContext) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException("No share activity")
            }
        }
        renderEpicAccount(context = unavailableShareContext)

        composeRule.onNodeWithText("EXPORTAR INFORME SIN SECRETOS").performClick()
        composeRule.onNodeWithText("No se pudo compartir el informe local.").assertExists()
    }

    @Test
    fun disconnectFailureIsShownWhenAccountDisappearsBeforeCachePurge() {
        val account = ConnectedGameAccount(
            id = "epic-ui-id",
            platform = GamePlatform.EPIC_GAMES,
            displayName = "Epic tester",
            publicId = "0123456789abcdef0123456789abcdef"
        )
        val accountsFlow = MutableStateFlow(listOf(account))
        val rendered = renderEpicAccount(accountsFlow = accountsFlow)

        composeRule.onNodeWithText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").assertExists()
        accountsFlow.value = emptyList()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(
                "No se completó el borrado local. Reintenta la desconexión."
            ).fetchSemanticsNodes().isNotEmpty()
        }
        Mockito.verify(rendered.library, Mockito.never()).removeForAccount("epic-ui-id")
    }

    @Test
    fun disconnectFailureIsShownWhenDurableCachePurgeThrows() {
        val rendered = renderEpicAccount()
        Mockito.doThrow(IllegalStateException("disk unavailable"))
            .`when`(rendered.library).removeForAccount("epic-ui-id")

        composeRule.onNodeWithText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(
                "No se completó el borrado local. Reintenta la desconexión."
            ).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun cancellationDuringDisconnectIsRethrownWithoutShowingFailure() {
        val attempted = AtomicBoolean(false)
        val rendered = renderEpicAccount()
        Mockito.doAnswer {
            attempted.set(true)
            throw CancellationException("cancelled")
        }.`when`(rendered.library).removeForAccount("epic-ui-id")

        composeRule.onNodeWithText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.remove_game)).performClick()
        composeRule.onNodeWithText("BORRAR DATOS LOCALES").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { attempted.get() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(
            "No se completó el borrado local. Reintenta la desconexión."
        ).assertDoesNotExist()
    }

}
