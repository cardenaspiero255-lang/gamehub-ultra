package com.cardenaspiero255.gamehubultra.ui.library

import com.cardenaspiero255.gamehubultra.data.ConnectedGameAccount
import com.cardenaspiero255.gamehubultra.data.SteamAccountSessionState
import com.cardenaspiero255.gamehubultra.data.SteamAccountVisibilityPolicy
import com.cardenaspiero255.gamehubultra.data.StoreLibraryGame
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import com.cardenaspiero255.gamehubultra.store.EpicConnectionHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedLibraryConnectionSummaryTest {
    private fun account(
        id: String,
        platform: GamePlatform,
        lastSyncedAtMillis: Long?
    ) = ConnectedGameAccount(
        id = id,
        platform = platform,
        displayName = id,
        publicId = id,
        lastSyncedAtMillis = lastSyncedAtMillis
    )

    private fun cached(accountId: String, platform: GamePlatform) = StoreLibraryGame(
        id = "$accountId-game",
        accountId = accountId,
        platform = platform,
        title = "$accountId cached game",
        platformGameId = "$accountId-game-id",
        artworkUrl = ""
    )

    @Test
    fun missingAccountsAreReportedPerStoreWithoutClaimingALink() {
        val summary = UnifiedLibraryConnectionSummaryFactory.create(
            accounts = emptyList(),
            activeAccountId = null,
            cachedStoreGames = emptyList(),
            nowMillis = 100_000L
        )

        assertEquals("Steam: sin cuenta vinculada.", summary.steam)
        assertEquals("Epic: sin cuenta vinculada.", summary.epic)
    }

    @Test
    fun steamUsesTheActiveAccountsActualCacheState() {
        val now = 100_000L
        val steam = account("steam-active", GamePlatform.STEAM, now - 1_000L)
        val summary = UnifiedLibraryConnectionSummaryFactory.create(
            accounts = listOf(steam),
            activeAccountId = steam.id,
            cachedStoreGames = listOf(cached(steam.id, GamePlatform.STEAM)),
            nowMillis = now
        )

        val expected = SteamAccountVisibilityPolicy.statusText(
            SteamAccountVisibilityPolicy.sessionState(
                lastSyncedAtMillis = steam.lastSyncedAtMillis,
                hasCachedGames = true,
                nowMillis = now
            )
        )
        assertEquals(SteamAccountVisibilityPolicy.statusText(SteamAccountSessionState.UNVERIFIED), expected)
        assertEquals(expected, summary.steam)
    }

    @Test
    fun steamDoesNotReportAnotherAccountsCacheAsTheActiveConnection() {
        val now = 100_000L
        val steam = account("steam-secondary", GamePlatform.STEAM, now - 1_000L)
        val summary = UnifiedLibraryConnectionSummaryFactory.create(
            accounts = listOf(steam),
            activeAccountId = null,
            cachedStoreGames = listOf(cached(steam.id, GamePlatform.STEAM)),
            nowMillis = now
        )

        assertEquals(
            "Steam: cuenta vinculada; selecciona una cuenta Steam activa.",
            summary.steam
        )
    }

    @Test
    fun epicStatusReflectsPerAccountCacheAgeWithoutClaimingLiveAuthentication() {
        val now = 60L * 24 * 60 * 60 * 1000
        val fresh = account("epic-fresh", GamePlatform.EPIC_GAMES, now - 1_000L)
        val stale = account("epic-stale", GamePlatform.EPIC_GAMES, now - 31L * 24 * 60 * 60 * 1000)
        val cached = listOf(
            cached(fresh.id, GamePlatform.EPIC_GAMES),
            cached(stale.id, GamePlatform.EPIC_GAMES)
        )
        val summary = UnifiedLibraryConnectionSummaryFactory.create(
            accounts = listOf(fresh, stale),
            activeAccountId = fresh.id,
            cachedStoreGames = cached,
            nowMillis = now
        )

        val expectedFresh = EpicConnectionHealth.statusText(fresh.lastSyncedAtMillis, true, now)
        val expectedStale = EpicConnectionHealth.statusText(stale.lastSyncedAtMillis, true, now)
        assertTrue(summary.epic.contains(expectedFresh))
        assertTrue(summary.epic.contains(expectedStale))
        assertTrue(summary.epic.contains("sesión no verificada"))
        assertTrue(summary.epic.contains("caché local antigua"))
    }
}
