package com.example.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.local.UserSettings
import com.example.data.local.WatchedQueryEntity
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: UserSettings,
    watchedQueries: List<WatchedQueryEntity>,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onMinDiscountChange: (Int) -> Unit,
    onVerifyHistoryChange: (Boolean) -> Unit,
    onMaxResultsChange: (Int) -> Unit,
    onCheckIntervalChange: (Int) -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onPreferAmazonAppChange: (Boolean) -> Unit,
    onAddWatchedQuery: (String) -> Unit,
    onToggleWatchedQuery: (WatchedQueryEntity) -> Unit,
    onDeleteWatchedQuery: (String) -> Unit,
    onSendTestNotification: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var newQueryText by remember { mutableStateOf("") }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "Scan & Alert Settings",
                    style = MaterialTheme.typography.headlineSmall,
                )
            }

            // Discount Threshold Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Minimum Sale Discount",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Scan Amazon for deals at or above this % off and verify against price history.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "${settings.minDiscountPercent}%",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Slider(
                            value = settings.minDiscountPercent.toFloat(),
                            onValueChange = { onMinDiscountChange(it.roundToInt()) },
                            valueRange = 5f..80f,
                            steps = 14,
                            modifier = Modifier.testTag("discount_threshold_slider"),
                        )

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Require Historical Verification",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "Verify Amazon sale prices against Google AI Search price history in background checks.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = settings.verifyAgainstHistory,
                                onCheckedChange = onVerifyHistoryChange,
                                modifier = Modifier.testTag("verify_history_switch"),
                            )
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Max Results Per Category",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "Controls how many pages deep each category searches on Amazon.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "${settings.maxResultsPerQuery}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Slider(
                            value = settings.maxResultsPerQuery.toFloat(),
                            onValueChange = { onMaxResultsChange(it.roundToInt()) },
                            valueRange = 10f..100f,
                            steps = 17,
                            modifier = Modifier.testTag("max_results_slider"),
                        )
                    }
                }
            }

            // Search Categories Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Amazon Search Categories",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Categories & items configured here are scanned on Amazon and separated into sections on your Dashboard.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = newQueryText,
                                onValueChange = { newQueryText = it },
                                label = { Text("Add category or item") },
                                placeholder = { Text("e.g. boardgames, strategy games") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("add_watched_query_input"),
                            )
                            Button(
                                onClick = {
                                    if (newQueryText.isNotBlank()) {
                                        onAddWatchedQuery(newQueryText)
                                        newQueryText = ""
                                    }
                                },
                                enabled = newQueryText.isNotBlank(),
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("add_watched_query_button"),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Add category")
                            }
                        }

                        watchedQueries.forEach { wq ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(wq.label, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = if (wq.lastScannedAtMs != null) {
                                            "Search: \"${wq.query}\" • ${wq.lastDealCount} verified deal(s)"
                                        } else {
                                            "Search: \"${wq.query}\""
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(
                                        checked = wq.isActive,
                                        onCheckedChange = { onToggleWatchedQuery(wq) },
                                    )
                                    IconButton(onClick = { onDeleteWatchedQuery(wq.query) }) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = "Delete category",
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Notifications & Background Frequency Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Notifications & Background Checks",
                            style = MaterialTheme.typography.titleMedium,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Push Alerts Enabled", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = if (hasNotificationPermission) {
                                        "System notification permission granted."
                                    } else {
                                        "System notification permission required."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = settings.notificationsEnabled,
                                onCheckedChange = onNotificationsEnabledChange,
                            )
                        }

                        if (!hasNotificationPermission) {
                            Button(onClick = onRequestNotificationPermission) {
                                Text("Grant Notification Permission")
                            }
                        }

                        Text(
                            text = "Background Scan Interval",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf(1, 6, 12, 24)) { hrs ->
                                FilterChip(
                                    selected = settings.checkIntervalHours == hrs,
                                    onClick = { onCheckIntervalChange(hrs) },
                                    label = { Text("Every ${hrs}h") },
                                )
                            }
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Open Directly in Amazon App", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Launch Amazon Shopping app to product page (falls back to browser if uninstalled).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = settings.preferAmazonApp,
                                onCheckedChange = onPreferAmazonAppChange,
                            )
                        }

                        OutlinedButton(
                            onClick = onSendTestNotification,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_notification_button"),
                        ) {
                            Icon(Icons.Filled.NotificationsActive, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Send Test Price-Drop Notification")
                        }
                    }
                }
            }

            // App & Updates Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "App & Updates",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Installed: DealScout v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                val pkg = context.packageName
                                val marketIntent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("market://details?id=$pkg"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                val webIntent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://play.google.com/store/apps/details?id=$pkg"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(marketIntent) }
                                    .onFailure { runCatching { context.startActivity(webIntent) } }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("check_app_update_button"),
                        ) {
                            Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Check for Updates on Google Play")
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}
