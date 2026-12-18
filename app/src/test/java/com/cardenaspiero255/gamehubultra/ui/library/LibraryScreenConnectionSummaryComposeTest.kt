package com.cardenaspiero255.gamehubultra.ui.library

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccount
import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccountsStateRepository
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import com.cardenaspiero255.gamehubultra.domain.PerformanceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryScreenConnectionSummaryComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun connectionSummaryTracksPersistedAccountsAndActiveAccountChanges() {
        val account = ConnectedGameAccount(
            id = "steam-library-screen-test",
            platform = GamePlatform.STEAM,
            displayName = "Steam test",
            publicId = "76561198000000001",
            lastSyncedAtMillis = null
        )
        val accountsFlow = MutableStateFlow(listOf(account))
        val activeAccountFlow = MutableStateFlow<String?>(account.id)
        val repository = Mockito.mock(ConnectedGameAccountsStateRepository::class.java)
        Mockito.`when`(repository.accountsFlow()).thenReturn(accountsFlow)
        Mockito.`when`(repository.activeAccountIdFlow()).thenReturn(activeAccountFlow)

        composeRule.setContent {
            LibraryScreen(
                modifier = Modifier,
                selectedGamePackage = null,
                favoriteGames = emptySet(),
                recentGamePackages = emptyList(),
                manualGamePackages = emptySet(),
                storeGames = emptyList(),
                allStoreGames = emptyList(),
                connectedAccountsRepository = repository,
                selectedProfile = PerformanceProfile.BALANCED,
                runtimeDiagnostics = null,
                sessionHistory = emptyList(),
                onGameSelected = {},
                onProfileSelected = {},
                onToggleFavorite = { _, _ -> },
                onGameOpened = {},
                onToggleManualGame = { _, _ -> },
                onOpenAssistant = {}
            )
        }

        composeRule.waitForIdle()
        composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(
            hasText("Sin biblioteca Steam local; inicia sesión para sincronizar.")
        )
        composeRule.onNodeWithText(
            "Sin biblioteca Steam local; inicia sesión para sincronizar."
        ).assertExists()
        composeRule.onNodeWithText("Epic: sin cuenta vinculada.").assertExists()

        activeAccountFlow.value = null
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction()).performScrollToNode(
            hasText("Steam: cuenta vinculada; selecciona una cuenta Steam activa.")
        )
        composeRule.onNodeWithText(
            "Steam: cuenta vinculada; selecciona una cuenta Steam activa."
        ).assertExists()
    }
}
