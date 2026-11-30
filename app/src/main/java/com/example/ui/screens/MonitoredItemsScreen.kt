package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.remote.AmazonProductListing
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.DiscountVerifier
import com.example.ui.MonitorLookupState
import com.example.ui.components.DealProductCard

@Composable
fun MonitoredItemsScreen(
    monitoredItems: List<TrackedItemWithHistory>,
    lookupState: MonitorLookupState,
    isAddingItem: Boolean,
    onLookupQueryChange: (String) -> Unit,
    onSearchSpecificItems: () -> Unit,
    onSaveSearchListing: (AmazonProductListing) -> Unit,
    onOpenTrackAsinDialog: () -> Unit,
    onOpenProductInAmazon: (String) -> Unit,
    onOpenItemSheet: (String) -> Unit,
    onToggleItemAlert: (String, Boolean) -> Unit,
    onToggleSaveToMonitor: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val savedAsins = monitoredItems.map { it.item.asin }.toSet()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Monitored Items",
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = "Save specific Amazon products from Dashboard or search below to monitor their price history.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenTrackAsinDialog,
                            modifier = Modifier.testTag("monitor_add_asin_button"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("URL/ASIN")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = lookupState.query,
                            onValueChange = onLookupQueryChange,
                            label = { Text("Search Amazon for specific item") },
                            placeholder = { Text("e.g. Wingspan, Terraforming Mars") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onSearchSpecificItems() }),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("monitor_search_input"),
                        )
                        Button(
                            onClick = onSearchSpecificItems,
                            enabled = !lookupState.isSearching && lookupState.query.isNotBlank(),
                            modifier = Modifier
                                .height(56.dp)
                                .testTag("monitor_search_button"),
                        ) {
                            Text("Find")
                        }
                    }
                }
            }

            if (lookupState.isSearching) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (lookupState.errorMessage != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Text(
                            text = lookupState.errorMessage,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            } else if (lookupState.matches.isNotEmpty()) {
                item {
                    Text(
                        text = "Search Results — Tap Save to Monitor",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(lookupState.matches.take(8), key = { "lookup_${it.asin}" }) { listing ->
                    val alreadySaved = savedAsins.contains(listing.asin)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenProductInAmazon(listing.asin) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            var showThumbFallback by remember(listing.imageUrl) {
                                mutableStateOf(listing.imageUrl.isNullOrBlank())
                            }
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(
                                        if (!showThumbFallback) Color.White else MaterialTheme.colorScheme.surfaceVariant,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (!listing.imageUrl.isNullOrBlank() && !showThumbFallback) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(listing.imageUrl)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = listing.title,
                                        contentScale = ContentScale.Fit,
                                        onError = { showThumbFallback = true },
                                        modifier = Modifier
                                            .size(56.dp)
                                            .padding(2.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.ShowChart,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = listing.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${DiscountVerifier.formatPrice(listing.currentPriceCents)} • ${listing.asin}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            FilledTonalButton(
                                onClick = { onSaveSearchListing(listing) },
                                enabled = !alreadySaved && !isAddingItem,
                                modifier = Modifier.testTag("save_lookup_${listing.asin}"),
                            ) {
                                Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (alreadySaved) "Saved" else "Save")
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Saved Monitor List",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "${monitoredItems.size} saved",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (monitoredItems.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "No Specific Items Saved Yet",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Search for a specific item above, paste an Amazon URL/ASIN, or tap the bookmark icon on any Dashboard deal to monitor it here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(monitoredItems, key = { "mon_${it.item.asin}" }) { tracked ->
                    DealProductCard(
                        asin = tracked.item.asin,
                        title = tracked.item.title,
                        imageUrl = tracked.item.imageUrl,
                        rating = tracked.item.rating,
                        reviewCount = tracked.item.reviewCount,
                        snapshots = tracked.snapshots,
                        analysis = tracked.analysis,
                        isAlertActive = tracked.item.isAlertActive,
                        isSavedToMonitor = true,
                        onOpenAmazon = { onOpenProductInAmazon(tracked.item.asin) },
                        onViewTrends = { onOpenItemSheet(tracked.item.asin) },
                        onToggleTrackOrAlert = {
                            onToggleItemAlert(tracked.item.asin, !tracked.item.isAlertActive)
                        },
                        onToggleSaveToMonitor = {
                            onToggleSaveToMonitor(tracked.item.asin, false)
                        },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}
