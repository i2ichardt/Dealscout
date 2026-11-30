package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.data.local.UserSettings
import com.example.data.remote.AmazonProductListing
import com.example.ui.SearchUiState
import com.example.ui.components.DealProductCard

private val PresetCategories = listOf(
    "board games",
    "strategy board games",
    "card games",
    "co-op board games",
    "family board games",
    "tabletop rpg",
)

@Composable
fun DiscoverScreen(
    searchState: SearchUiState,
    settings: UserSettings,
    onQueryChange: (String) -> Unit,
    onDiscountOverrideChange: (Int?) -> Unit,
    onSearch: (String?) -> Unit,
    onFetchCamelTopDrops: () -> Unit,
    onAddWatchedQuery: (String) -> Unit,
    onTrackListing: (AmazonProductListing) -> Unit,
    onOpenProductInAmazon: (String) -> Unit,
    onOpenItemSheet: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var verifiedOnly by remember { mutableStateOf(false) }

    val activeDiscountThreshold = searchState.discountFilterOverride ?: settings.minDiscountPercent
    val displayedResults = remember(searchState.results, verifiedOnly) {
        if (verifiedOnly) {
            searchState.results.filter { it.analysis.meetsThreshold }
        } else {
            searchState.results
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Search Amazon Deals",
                        style = MaterialTheme.typography.headlineSmall,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = searchState.query,
                            onValueChange = onQueryChange,
                            label = { Text("Search board games or any item") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onSearch(null) }),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("amazon_search_input"),
                        )
                        Button(
                            onClick = { onSearch(null) },
                            enabled = !searchState.isLoading,
                            modifier = Modifier
                                .height(56.dp)
                                .testTag("amazon_search_button"),
                        ) {
                            Text("Go")
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PresetCategories) { preset ->
                            FilterChip(
                                selected = searchState.query.equals(preset, ignoreCase = true),
                                onClick = {
                                    onQueryChange(preset)
                                    onSearch(preset)
                                },
                                label = {
                                    Text(preset.replaceFirstChar { it.uppercase() })
                                },
                            )
                        }
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        item {
                            FilterChip(
                                selected = searchState.discountFilterOverride == null,
                                onClick = { onDiscountOverrideChange(null) },
                                label = { Text("Settings (${settings.minDiscountPercent}%+)") },
                            )
                        }
                        items(listOf(15, 25, 40, 50)) { pct ->
                            FilterChip(
                                selected = searchState.discountFilterOverride == pct,
                                onClick = { onDiscountOverrideChange(pct) },
                                label = { Text("$pct%+ off") },
                            )
                        }
                        item {
                            FilterChip(
                                selected = verifiedOnly,
                                onClick = { verifiedOnly = !verifiedOnly },
                                label = { Text("Meets Threshold") },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onFetchCamelTopDrops,
                            enabled = !searchState.isLoading,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("camel_top_drops_button"),
                        ) {
                            Text("Camel Top Drops")
                        }
                        OutlinedButton(
                            onClick = { onAddWatchedQuery(searchState.query) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("watch_query_button"),
                        ) {
                            Icon(Icons.Filled.BookmarkAdd, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Auto-Watch")
                        }
                    }

                    Text(
                        text = "Direct Amazon + CamelCamelCamel • Min $activeDiscountThreshold% filter",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (searchState.isLoading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Searching Amazon directly...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else if (searchState.errorMessage != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = searchState.errorMessage,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(onClick = { onSearch(null) }) {
                                Text("Retry Search")
                            }
                        }
                    }
                }
            } else if (!searchState.hasSearched) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Ready to Scout Amazon",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Tap Go or choose a preset category like Board Games to search live Amazon deals and verify each discount against recorded price history.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = { onSearch("board games") },
                                modifier = Modifier.testTag("quick_search_board_games_button"),
                            ) {
                                Text("Search Board Games on Sale (${activeDiscountThreshold}%+)")
                            }
                        }
                    }
                }
            } else if (displayedResults.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "No matching items found",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Try lowering the discount % filter or searching a broader keyword on Amazon.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(displayedResults, key = { it.listing.asin }) { item ->
                    DealProductCard(
                        asin = item.listing.asin,
                        title = item.listing.title,
                        imageUrl = item.listing.imageUrl,
                        rating = item.listing.rating,
                        reviewCount = item.listing.reviewCount,
                        snapshots = item.snapshots,
                        analysis = item.analysis,
                        isAlertActive = item.isTracked,
                        isTracked = item.isTracked,
                        onOpenAmazon = { onOpenProductInAmazon(item.listing.asin) },
                        onViewTrends = {
                            if (!item.isTracked) onTrackListing(item.listing)
                            onOpenItemSheet(item.listing.asin)
                        },
                        onToggleTrackOrAlert = { onTrackListing(item.listing) },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}
