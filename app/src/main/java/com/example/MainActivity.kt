package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.domain.AmazonAppNavigator
import com.example.domain.VerificationStatus
import com.example.ui.DealScoutViewModel
import com.example.ui.components.AmazonCaptchaWebViewDialog
import com.example.ui.components.GoogleAiBackgroundHost
import com.example.ui.components.GoogleAiModeWebViewDialog
import com.example.ui.components.ItemTrendBottomSheet
import com.example.ui.components.TrackAsinDialog
import com.example.ui.screens.AlertsLogScreen
import com.example.ui.screens.AllTimeLowsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.MonitoredItemsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.DealScoutTheme
import kotlinx.serialization.Serializable

@Serializable data object DashboardRoute
@Serializable data object AllTimeLowsRoute
@Serializable data object MonitoredRoute
@Serializable data object AlertsRoute
@Serializable data object SettingsRoute

private data class NavDestinationItem<T : Any>(
    val route: T,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DealScoutTheme {
                DealScoutApp()
            }
        }
    }
}

@Composable
fun DealScoutApp() {
    val context = LocalContext.current
    val app = context.applicationContext as DealScoutApplication
    val viewModel: DealScoutViewModel = viewModel(factory = DealScoutViewModel.Factory(app))

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val trackedItems by viewModel.trackedItems.collectAsStateWithLifecycle()
    val watchedQueries by viewModel.watchedQueries.collectAsStateWithLifecycle()
    val alertEvents by viewModel.alertEvents.collectAsStateWithLifecycle()
    val unreadAlertCount by viewModel.unreadAlertCount.collectAsStateWithLifecycle()
    val dashboardState by viewModel.dashboardState.collectAsStateWithLifecycle()
    val monitorLookupState by viewModel.monitorLookupState.collectAsStateWithLifecycle()
    val aiQueueState by viewModel.aiQueueState.collectAsStateWithLifecycle()
    val onlyAiVerified by viewModel.onlyAiVerified.collectAsStateWithLifecycle()

    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotificationPermission = granted
    }

    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    var showTrackDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(dashboardState.statusMessage) {
        val msg = dashboardState.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val allTimeLowCount = remember(trackedItems) {
        trackedItems.count { it.analysis.status == VerificationStatus.ALL_TIME_LOW }
    }

    val destinations = remember {
        listOf(
            NavDestinationItem(
                route = DashboardRoute,
                labelRes = R.string.nav_dashboard,
                selectedIcon = Icons.Filled.Dashboard,
                unselectedIcon = Icons.Outlined.Dashboard,
                tag = "nav_dashboard",
            ),
            NavDestinationItem(
                route = AllTimeLowsRoute,
                labelRes = R.string.nav_all_time_lows,
                selectedIcon = Icons.Filled.Verified,
                unselectedIcon = Icons.Outlined.Verified,
                tag = "nav_all_time_lows",
            ),
            NavDestinationItem(
                route = MonitoredRoute,
                labelRes = R.string.nav_monitor,
                selectedIcon = Icons.Filled.Bookmark,
                unselectedIcon = Icons.Outlined.BookmarkBorder,
                tag = "nav_monitor",
            ),
            NavDestinationItem(
                route = AlertsRoute,
                labelRes = R.string.nav_alerts,
                selectedIcon = Icons.Filled.Notifications,
                unselectedIcon = Icons.Outlined.Notifications,
                tag = "nav_alerts",
            ),
            NavDestinationItem(
                route = SettingsRoute,
                labelRes = R.string.nav_settings,
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                tag = "nav_settings",
            ),
        )
    }

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val openInAmazon: (String) -> Unit = { asin ->
        AmazonAppNavigator.openAmazonProduct(
            context = context,
            asin = asin,
            preferAmazonApp = settings.preferAmazonApp,
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        GoogleAiBackgroundHost(fetcher = app.container.googleAiFetcher)

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        destinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    NavIconWithBadge(
                                        icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        label = stringResource(dest.labelRes),
                                        badgeCount = when (dest.route) {
                                            AlertsRoute -> unreadAlertCount
                                            AllTimeLowsRoute -> allTimeLowCount
                                            else -> 0
                                        },
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.tag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        destinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    NavIconWithBadge(
                                        icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        label = stringResource(dest.labelRes),
                                        badgeCount = when (dest.route) {
                                            AlertsRoute -> unreadAlertCount
                                            AllTimeLowsRoute -> allTimeLowCount
                                            else -> 0
                                        },
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.tag),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = DashboardRoute,
                    ) {
                        composable<DashboardRoute> {
                            DashboardScreen(
                                trackedItems = trackedItems,
                                watchedQueries = watchedQueries,
                                settings = settings,
                                dashboardState = dashboardState,
                                aiQueueState = aiQueueState,
                                onlyAiVerified = onlyAiVerified,
                                hasNotificationPermission = hasNotificationPermission,
                                onRequestNotificationPermission = requestNotifications,
                                onToggleOnlyAiVerified = viewModel::setOnlyAiVerified,
                                onScanNow = { viewModel.runManualScan() },
                                onOpenSettings = { navigateTo(SettingsRoute) },
                                onOpenProductInAmazon = openInAmazon,
                                onOpenItemSheet = viewModel::openDetailSheet,
                                onToggleItemAlert = viewModel::toggleItemAlert,
                                onToggleSaveToMonitor = viewModel::toggleSaveToMonitor,
                            )
                        }

                        composable<AllTimeLowsRoute> {
                            AllTimeLowsScreen(
                                trackedItems = trackedItems,
                                aiQueueState = aiQueueState,
                                isScanning = dashboardState.isScanning,
                                onScanNow = { viewModel.runManualScan() },
                                onBackToDashboard = { navigateTo(DashboardRoute) },
                                onOpenProductInAmazon = openInAmazon,
                                onOpenItemSheet = viewModel::openDetailSheet,
                                onToggleItemAlert = viewModel::toggleItemAlert,
                                onToggleSaveToMonitor = viewModel::toggleSaveToMonitor,
                            )
                        }

                        composable<MonitoredRoute> {
                            val monitoredItems = remember(trackedItems) {
                                trackedItems.filter { it.item.isSpecificWatchlist }
                            }
                            MonitoredItemsScreen(
                                monitoredItems = monitoredItems,
                                lookupState = monitorLookupState,
                                aiQueueState = aiQueueState,
                                isAddingItem = dashboardState.isAddingItem,
                                onLookupQueryChange = viewModel::updateMonitorLookupQuery,
                                onSearchSpecificItems = viewModel::findSpecificItemsToMonitor,
                                onSaveSearchListing = viewModel::saveSpecificListingToMonitor,
                                onOpenTrackAsinDialog = { showTrackDialog = true },
                                onOpenProductInAmazon = openInAmazon,
                                onOpenItemSheet = viewModel::openDetailSheet,
                                onToggleItemAlert = viewModel::toggleItemAlert,
                                onToggleSaveToMonitor = viewModel::toggleSaveToMonitor,
                            )
                        }

                        composable<AlertsRoute> {
                            AlertsLogScreen(
                                alerts = alertEvents,
                                onMarkAllRead = viewModel::markAllAlertsRead,
                                onMarkRead = viewModel::markAlertRead,
                                onOpenProductInAmazon = openInAmazon,
                            )
                        }

                        composable<SettingsRoute> {
                            SettingsScreen(
                                settings = settings,
                                watchedQueries = watchedQueries,
                                hasNotificationPermission = hasNotificationPermission,
                                onRequestNotificationPermission = requestNotifications,
                                onMinDiscountChange = viewModel::setMinDiscountPercent,
                                onVerifyHistoryChange = viewModel::setVerifyAgainstHistory,
                                onMaxResultsChange = viewModel::setMaxResultsPerQuery,
                                onCheckIntervalChange = viewModel::setCheckIntervalHours,
                                onNotificationsEnabledChange = viewModel::setNotificationsEnabled,
                                onPreferAmazonAppChange = viewModel::setPreferAmazonApp,
                                onAddWatchedQuery = viewModel::addWatchedQuery,
                                onToggleWatchedQuery = viewModel::toggleWatchedQuery,
                                onDeleteWatchedQuery = viewModel::deleteWatchedQuery,
                                onSendTestNotification = {
                                    if (!hasNotificationPermission) {
                                        requestNotifications()
                                    } else {
                                        viewModel.sendTestNotification()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTrackDialog) {
        TrackAsinDialog(
            isLoading = dashboardState.isAddingItem,
            onDismiss = { showTrackDialog = false },
            onSubmit = { input, targetPrice, customDiscount ->
                viewModel.trackAsinOrUrl(input, targetPrice, customDiscount)
                showTrackDialog = false
            },
        )
    }

    val sheetItem = dashboardState.detailSheetAsin?.let { asin ->
        trackedItems.firstOrNull { it.item.asin == asin }
    }
    if (sheetItem != null) {
        ItemTrendBottomSheet(
            tracked = sheetItem,
            defaultMinDiscount = settings.minDiscountPercent,
            onDismiss = { viewModel.openDetailSheet(null) },
            onOpenAmazon = { openInAmazon(sheetItem.item.asin) },
            onAutoVerifyAiSearch = { viewModel.verifyItemWithAiSearch(sheetItem.item.asin) },
            onOpenGoogleAiModeSearch = { viewModel.openAiModeSearch(sheetItem.item.asin) },
            onToggleAlert = { active -> viewModel.toggleItemAlert(sheetItem.item.asin, active) },
            onUpdateThreshold = { targetDollars, minPct ->
                viewModel.updateItemThreshold(sheetItem.item.asin, targetDollars, minPct)
            },
            onDelete = { viewModel.deleteTrackedItem(sheetItem.item.asin) },
        )
    }

    val aiModeItem = dashboardState.aiModeSearchAsin?.let { asin ->
        trackedItems.firstOrNull { it.item.asin == asin }
    }
    if (aiModeItem != null) {
        GoogleAiModeWebViewDialog(
            asin = aiModeItem.item.asin,
            title = aiModeItem.item.title,
            currentPriceCents = aiModeItem.item.currentPriceCents,
            onDismiss = { viewModel.openAiModeSearch(null) },
            onResultParsed = viewModel::saveAiModeResult,
        )
    }

    val captchaUrl = dashboardState.captchaUrl
    if (!captchaUrl.isNullOrBlank()) {
        AmazonCaptchaWebViewDialog(
            url = captchaUrl,
            onDismiss = { viewModel.dismissCaptchaDialog(retryAfterSuccess = false) },
            onVerificationCompleted = { viewModel.dismissCaptchaDialog(retryAfterSuccess = true) },
        )
    }
}

@Composable
private fun NavIconWithBadge(
    icon: ImageVector,
    label: String,
    badgeCount: Int,
) {
    if (badgeCount > 0) {
        BadgedBox(badge = { Badge { Text(badgeCount.toString()) } }) {
            Icon(imageVector = icon, contentDescription = label)
        }
    } else {
        Icon(imageVector = icon, contentDescription = label)
    }
}
