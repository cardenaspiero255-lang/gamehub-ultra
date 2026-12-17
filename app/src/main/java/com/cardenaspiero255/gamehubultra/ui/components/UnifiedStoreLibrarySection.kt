package com.cardenaspiero255.gamehubultra.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cardenaspiero255.gamehubultra.GameInfo
import com.cardenaspiero255.gamehubultra.data.StoreLibraryGame
import com.cardenaspiero255.gamehubultra.data.UnifiedCrossStoreLibrary
import com.cardenaspiero255.gamehubultra.data.UnifiedLibraryFilters
import com.cardenaspiero255.gamehubultra.data.UnifiedLibrarySource
import com.cardenaspiero255.gamehubultra.domain.GamePlatform
import com.cardenaspiero255.gamehubultra.ui.library.state.LibraryLocalFilter
import com.cardenaspiero255.gamehubultra.ui.theme.GameHubUiTokens

/**
 * CAR-59: offline, read-only projection over the local app catalog and persisted store cache.
 * Store identity remains separate from title grouping; no ownership is inferred from a match.
 */
@Composable
internal fun UnifiedStoreLibrarySection(
    installedGames: List<GameInfo>,
    cachedStoreGames: List<StoreLibraryGame>,
    favoritePackages: Set<String>,
    recentPackages: List<String>,
    steamConnectionStatus: String,
    epicConnectionStatus: String,
    query: String,
    localFilter: LibraryLocalFilter
) {
    var selectedSourceName by rememberSaveable { mutableStateOf("ALL") }
    val source = UnifiedLibrarySource.entries.firstOrNull { it.name == selectedSourceName }
    val groups = remember(
        installedGames,
        cachedStoreGames,
        favoritePackages,
        recentPackages,
        query,
        localFilter,
        source
    ) {
        UnifiedCrossStoreLibrary.build(
            installedGames = installedGames,
            storeGames = cachedStoreGames,
            favoritePackages = favoritePackages,
            recentPackages = recentPackages,
            filters = UnifiedLibraryFilters(
                query = query,
                source = source,
                favoritesOnly = localFilter == LibraryLocalFilter.FAVORITES,
                recentOnly = localFilter == LibraryLocalFilter.RECENT
            )
        )
    }
    val validStoreGames = remember(cachedStoreGames) {
        cachedStoreGames.filter { game ->
            game.title.isNotBlank() &&
                game.accountId.isNotBlank() &&
                game.platformGameId.isNotBlank()
        }.distinctBy { game ->
            Triple(game.platform, game.accountId.trim(), game.platformGameId.trim())
        }
    }
    val steamCachedCount = validStoreGames.count { it.platform == GamePlatform.STEAM }
    val epicCachedCount = validStoreGames.count { it.platform == GamePlatform.EPIC_GAMES }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(GameHubUiTokens.compactCardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "BIBLIOTECA UNIFICADA · ${groups.size} títulos",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                "Instalados + Steam + Epic · metadatos de tiendas en caché",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Steam: $steamCachedCount en caché · sesión no verificada",
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                "Epic: $epicCachedCount juegos visibles en caché",
                style = MaterialTheme.typography.labelSmall
            )
            Text(steamConnectionStatus, style = MaterialTheme.typography.bodySmall)
            Text(epicConnectionStatus, style = MaterialTheme.typography.bodySmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(
                    listOf(
                        "ALL" to "Todos",
                        UnifiedLibrarySource.INSTALLED.name to "Instalados",
                        UnifiedLibrarySource.STEAM.name to "Steam",
                        UnifiedLibrarySource.EPIC_GAMES.name to "Epic"
                    )
                ) { (sourceId, label) ->
                    FilterChip(
                        modifier = Modifier.testTag("unified-source-${sourceId.lowercase()}"),
                        selected = selectedSourceName == sourceId,
                        onClick = { selectedSourceName = sourceId },
                        label = { Text(label) }
                    )
                }
            }
            if (groups.isEmpty()) {
                Text("Sin juegos para estos filtros; los datos locales permanecen guardados.")
            } else {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(groups, key = { it.key }) { group ->
                        Surface(
                            modifier = Modifier.size(215.dp, 114.dp),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    group.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1
                                )
                                Text(
                                    group.copies.joinToString(" · ") { copy ->
                                        when (copy.identity.source) {
                                            UnifiedLibrarySource.INSTALLED -> "Instalado"
                                            UnifiedLibrarySource.STEAM -> "Steam"
                                            UnifiedLibrarySource.EPIC_GAMES -> "Epic"
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2
                                )
                                Text(
                                    if (group.possibleCrossStoreMatch) {
                                        "Coincidencia de título · origen independiente"
                                    } else if (group.copies.any { it.installed }) {
                                        "Aplicación local"
                                    } else {
                                        "Caché local · sesión no verificada"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
