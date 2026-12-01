package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.TrackedItemEntity
import com.example.data.local.UserSettings
import com.example.data.repository.AiQueueState
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.DiscountVerifier
import com.example.ui.DashboardActionState
import com.example.ui.components.DealProductCard
import com.example.ui.screens.AllTimeLowsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.theme.DealScoutTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp")
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("DealScout", appName)
    }

    @Test
    fun `DealProductCard shows real dollar savings and keeps trend button`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 3000,
            listPriceCents = 4999,
            snapshots = emptyList(),
            minDiscountPercent = 20,
            verifyAgainstHistory = true,
            aiAvgCents = 4500,
            aiLowCents = 3000,
            aiHighCents = 5500,
        )

        composeRule.setContent {
            DealScoutTheme {
                DealProductCard(
                    asin = "B00U26V4VQ",
                    title = "Codenames Board Game",
                    imageUrl = null,
                    rating = 4.8f,
                    reviewCount = 1200,
                    analysis = analysis,
                    isAlertActive = true,
                    onOpenAmazon = {},
                    onViewTrends = {},
                )
            }
        }

        composeRule.onNodeWithTag("deal_real_savings_B00U26V4VQ", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Save $15.00", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("trend_button_B00U26V4VQ", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `Dashboard All-Time Lows tab filters to all-time low items`() {
        val allTimeLow = TrackedItemWithHistory(
            item = TrackedItemEntity(
                asin = "B00ATL0001",
                title = "All Time Low Game",
                imageUrl = null,
                categoryQuery = "Boardgames",
                currentPriceCents = 2000,
                listPriceCents = 4000,
                aiAvgPriceCents = 3500,
                aiLowPriceCents = 2000,
                aiHighPriceCents = 4500,
                aiSummary = "Lowest ever",
                aiLastFetchedAtMs = 1L,
                targetPriceCents = null,
                customMinDiscountPercent = null,
                rating = 4.9f,
                reviewCount = 500,
                dealBadge = "Limited time deal",
                isAlertActive = true,
                isSpecificWatchlist = false,
                lastCheckedAtMs = 1L,
                createdAtMs = 1L,
            ),
            snapshots = emptyList(),
            analysis = DiscountVerifier.analyze(
                currentPriceCents = 2000,
                listPriceCents = 4000,
                snapshots = emptyList(),
                minDiscountPercent = 20,
                verifyAgainstHistory = true,
                aiAvgCents = 3500,
                aiLowCents = 2000,
                aiHighCents = 4500,
            ),
        )
        val regularSale = TrackedItemWithHistory(
            item = allTimeLow.item.copy(
                asin = "B00GEN0002",
                title = "Regular Genuine Sale",
                currentPriceCents = 2500,
                aiLowPriceCents = 1800,
            ),
            snapshots = emptyList(),
            analysis = DiscountVerifier.analyze(
                currentPriceCents = 2500,
                listPriceCents = 4000,
                snapshots = emptyList(),
                minDiscountPercent = 20,
                verifyAgainstHistory = true,
                aiAvgCents = 3500,
                aiLowCents = 1800,
                aiHighCents = 4500,
            ),
        )

        composeRule.setContent {
            DealScoutTheme {
                DashboardScreen(
                    trackedItems = listOf(allTimeLow, regularSale),
                    watchedQueries = emptyList(),
                    settings = UserSettings(),
                    dashboardState = DashboardActionState(),
                    aiQueueState = AiQueueState(),
                    onlyAiVerified = false,
                    hasNotificationPermission = true,
                    onRequestNotificationPermission = {},
                    onToggleOnlyAiVerified = {},
                    onScanNow = {},
                    onOpenSettings = {},
                    onOpenProductInAmazon = {},
                    onOpenItemSheet = {},
                    onToggleItemAlert = { _, _ -> },
                    onToggleSaveToMonitor = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithTag("dashboard_list")
            .performScrollToNode(hasTestTag("dashboard_tab_all_time_lows"))
        composeRule.onNodeWithTag("dashboard_tab_all_time_lows").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("dashboard_list")
            .performScrollToNode(hasTestTag("deal_card_B00ATL0001"))
        composeRule.onNodeWithTag("deal_card_B00ATL0001").assertIsDisplayed()
        composeRule.onNodeWithTag("deal_card_B00GEN0002").assertDoesNotExist()
    }

    @Test
    fun `AllTimeLowsScreen displays only verified all-time low deals`() {
        val allTimeLow = TrackedItemWithHistory(
            item = TrackedItemEntity(
                asin = "B00ATL0001",
                title = "All Time Low Game",
                imageUrl = null,
                categoryQuery = "Boardgames",
                currentPriceCents = 2000,
                listPriceCents = 4000,
                aiAvgPriceCents = 3500,
                aiLowPriceCents = 2000,
                aiHighPriceCents = 4500,
                aiSummary = "Lowest ever",
                aiLastFetchedAtMs = 1L,
                targetPriceCents = null,
                customMinDiscountPercent = null,
                rating = 4.9f,
                reviewCount = 500,
                dealBadge = "Limited time deal",
                isAlertActive = true,
                isSpecificWatchlist = false,
                lastCheckedAtMs = 1L,
                createdAtMs = 1L,
            ),
            snapshots = emptyList(),
            analysis = DiscountVerifier.analyze(
                currentPriceCents = 2000,
                listPriceCents = 4000,
                snapshots = emptyList(),
                minDiscountPercent = 20,
                verifyAgainstHistory = true,
                aiAvgCents = 3500,
                aiLowCents = 2000,
                aiHighCents = 4500,
            ),
        )
        val regularSale = TrackedItemWithHistory(
            item = allTimeLow.item.copy(
                asin = "B00GEN0002",
                title = "Regular Genuine Sale",
                currentPriceCents = 2500,
                aiLowPriceCents = 1800,
            ),
            snapshots = emptyList(),
            analysis = DiscountVerifier.analyze(
                currentPriceCents = 2500,
                listPriceCents = 4000,
                snapshots = emptyList(),
                minDiscountPercent = 20,
                verifyAgainstHistory = true,
                aiAvgCents = 3500,
                aiLowCents = 1800,
                aiHighCents = 4500,
            ),
        )

        composeRule.setContent {
            DealScoutTheme {
                AllTimeLowsScreen(
                    trackedItems = listOf(allTimeLow, regularSale),
                    aiQueueState = AiQueueState(),
                    isScanning = false,
                    onScanNow = {},
                    onBackToDashboard = {},
                    onOpenProductInAmazon = {},
                    onOpenItemSheet = {},
                    onToggleItemAlert = { _, _ -> },
                    onToggleSaveToMonitor = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithTag("deal_card_B00ATL0001").assertIsDisplayed()
        composeRule.onNodeWithText("Save $15.00").assertIsDisplayed()
        composeRule.onNodeWithTag("deal_card_B00GEN0002").assertDoesNotExist()
    }
}
