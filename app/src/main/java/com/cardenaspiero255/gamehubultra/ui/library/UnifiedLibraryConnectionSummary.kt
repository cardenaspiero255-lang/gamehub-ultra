package com.cardenaspiero255.gamehubultra.ui.library

import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccount
import com.cardenaspiero255.gamehubultra.data.SteamAccountVisibilityPolicy
import com.cardenaspiero255.gamehubultra.data.StoreLibraryGame
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import com.cardenaspiero255.gamehubultra.store.EpicConnectionHealth

/** Safe, per-provider connection status derived from persisted accounts and cache metadata. */
internal data class UnifiedLibraryConnectionSummary(
    val steam: String,
    val epic: String
)

internal object UnifiedLibraryConnectionSummaryFactory {
    fun create(
        accounts: List<ConnectedGameAccount>,
        activeAccountId: String?,
        cachedStoreGames: List<StoreLibraryGame>,
        nowMillis: Long
    ): UnifiedLibraryConnectionSummary {
        val steamAccounts = accounts.filter { it.platform == GamePlatform.STEAM }
        val activeSteamAccount = steamAccounts.firstOrNull { it.id == activeAccountId }
        val steamStatus = when {
            activeSteamAccount != null -> {
                val hasCachedGames = cachedStoreGames.any { game ->
                    game.platform == GamePlatform.STEAM &&
                        game.accountId == activeSteamAccount.id
                }
                val state = SteamAccountVisibilityPolicy.sessionState(
                    lastSyncedAtMillis = activeSteamAccount.lastSyncedAtMillis,
                    hasCachedGames = hasCachedGames,
                    nowMillis = nowMillis
                )
                SteamAccountVisibilityPolicy.statusText(state)
            }
            steamAccounts.isEmpty() -> "Steam: sin cuenta vinculada."
            else -> "Steam: cuenta vinculada; selecciona una cuenta Steam activa."
        }

        val epicStatuses = accounts
            .filter { it.platform == GamePlatform.EPIC_GAMES }
            .map { account ->
                val hasCachedGames = cachedStoreGames.any { game ->
                    game.platform == GamePlatform.EPIC_GAMES && game.accountId == account.id
                }
                EpicConnectionHealth.statusText(
                    lastSyncedAtMillis = account.lastSyncedAtMillis,
                    hasCachedGames = hasCachedGames,
                    nowMillis = nowMillis
                )
            }
            .distinct()
        val epicStatus = epicStatuses.joinToString(" · ")
            .ifBlank { "Epic: sin cuenta vinculada." }

        return UnifiedLibraryConnectionSummary(
            steam = steamStatus,
            epic = epicStatus
        )
    }
}
