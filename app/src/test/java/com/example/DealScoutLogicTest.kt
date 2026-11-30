package com.example

import com.example.data.local.PriceSnapshotEntity
import com.example.data.remote.AmazonDirectService
import com.example.data.remote.CamelCamelCamelService
import com.example.data.remote.GoogleAiModeParser
import com.example.domain.AmazonAppNavigator
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DealScoutLogicTest {

    @Test
    fun `extractAsin parses raw ASIN and Amazon dp URLs`() {
        assertEquals("B00U26V4VQ", AmazonAppNavigator.extractAsin("b00u26v4vq"))
        assertEquals(
            "B08N5WRWNW",
            AmazonAppNavigator.extractAsin("https://www.amazon.com/Catan-Studio-Board-Game/dp/B08N5WRWNW/ref=sr_1_1"),
        )
        assertEquals(
            "B01N5BI55R",
            AmazonAppNavigator.extractAsin("https://www.amazon.com/gp/product/B01N5BI55R?tag=abc"),
        )
    }

    @Test
    fun `discount verifier sets both Amazon and Camel verification flags when both confirm`() {
        val snapshots = listOf(
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4500, listPriceCents = 5500, recordedAtMs = 1L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4400, listPriceCents = 5500, recordedAtMs = 2L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 2999, listPriceCents = 5500, recordedAtMs = 3L, source = "AMAZON"),
        )

        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2999,
            listPriceCents = 5500,
            amazonTypicalPriceCents = 4500,
            snapshots = snapshots,
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            camelAvgCents = 4600,
            camelLowCents = 3100,
            camelHighCents = 5500,
        )

        assertTrue(analysis.meetsThreshold)
        assertEquals(VerificationStatus.ALL_TIME_LOW, analysis.status)
        assertEquals(true, analysis.amazonHistoryVerified)
        assertEquals(true, analysis.camelHistoryVerified)
        assertTrue(analysis.isVerifiedByAnySource)
    }

    @Test
    fun `discount verifier marks inflated list price false on both Amazon and Camel`() {
        val snapshots = listOf(
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 3000, listPriceCents = 6000, recordedAtMs = 1L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 3100, listPriceCents = 6000, recordedAtMs = 2L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 2900, listPriceCents = 6000, recordedAtMs = 3L, source = "AMAZON"),
        )

        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2900,
            listPriceCents = 6000,
            amazonTypicalPriceCents = 3050,
            snapshots = snapshots,
            minDiscountPercent = 30,
            verifyAgainstHistory = true,
            camelAvgCents = 3099,
            camelLowCents = 2850,
            camelHighCents = 4500,
        )

        assertFalse(analysis.meetsThreshold)
        assertEquals(VerificationStatus.INFLATED_LIST_PRICE, analysis.status)
        assertEquals(false, analysis.amazonHistoryVerified)
        assertEquals(false, analysis.camelHistoryVerified)
        assertFalse(analysis.isVerifiedByAnySource)
    }

    @Test
    fun `discount verifier handles Camel verified while Amazon history missing`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2699,
            listPriceCents = 5999,
            amazonTypicalPriceCents = null,
            snapshots = listOf(
                PriceSnapshotEntity(asin = "B00CAMEL99", priceCents = 2699, listPriceCents = 5999, recordedAtMs = 100L, source = "AMAZON"),
            ),
            minDiscountPercent = 30,
            verifyAgainstHistory = true,
            camelAvgCents = 4499,
            camelLowCents = 2799,
            camelHighCents = 5999,
        )

        assertTrue(analysis.meetsThreshold)
        assertEquals(VerificationStatus.ALL_TIME_LOW, analysis.status)
        assertNull(analysis.amazonHistoryVerified)
        assertEquals(true, analysis.camelHistoryVerified)
        assertTrue(analysis.isVerifiedByAnySource)
    }

    @Test
    fun `isVerifiedByAnySource is true when only Amazon verifies and Camel does not`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2500,
            listPriceCents = 5000,
            amazonTypicalPriceCents = 4000,
            snapshots = listOf(
                PriceSnapshotEntity(asin = "B00AMZONLY", priceCents = 2500, listPriceCents = 5000, recordedAtMs = 100L, source = "AMAZON"),
            ),
            minDiscountPercent = 30,
            verifyAgainstHistory = true,
            camelAvgCents = 2800,
            camelLowCents = 2200,
            camelHighCents = 4500,
        )

        assertEquals(true, analysis.amazonHistoryVerified)
        assertEquals(false, analysis.camelHistoryVerified)
        assertTrue(analysis.isVerifiedByAnySource)
    }

    @Test
    fun `camel product html parser extracts summary stats and chart points`() {
        val camelHtml = """
            <html>
              <head><meta property="og:title" content="Wingspan Board Game" /></head>
              <body>
                <table>
                  <tr><td>Current</td><td>$34.99</td></tr>
                  <tr><td>Highest</td><td>$65.00</td></tr>
                  <tr><td>Lowest</td><td>$29.50</td></tr>
                  <tr><td>Average</td><td>$49.80</td></tr>
                </table>
                <script>
                  var series = [[1700000000000, 49.80], [1705000000000, 34.99]];
                </script>
              </body>
            </html>
        """.trimIndent()

        val camel = CamelCamelCamelService(AmazonDirectService.defaultOkHttpClient())
        val parsed = camel.parseCamelProductHtml(camelHtml, "B07YQ641NQ")

        assertNotNull(parsed)
        assertEquals("Wingspan Board Game", parsed!!.title)
        assertEquals(3499, parsed.currentPriceCents)
        assertEquals(6500, parsed.highestPriceCents)
        assertEquals(2950, parsed.lowestPriceCents)
        assertEquals(4980, parsed.averagePriceCents)
        assertEquals(2, parsed.historyPoints.size)
    }

    @Test
    fun `amazon search html parser extracts product price and list price`() {
        val sampleHtml = """
            <div data-asin="B00U26V4VQ" data-component-type="s-search-result">
                <h2><a href="/dp/B00U26V4VQ"><span>Catan Board Game 5th Edition</span></a></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/81catan.jpg" />
                <span class="a-price" data-a-color="base"><span class="a-offscreen">$29.97</span></span>
                <span class="a-price a-text-price" data-a-strike="true"><span class="a-offscreen">$49.99</span></span>
                <span>4.8 out of 5 stars</span>
                <span aria-label="14,210 ratings">14,210</span>
                <span>Limited time deal</span>
            </div>
        """.trimIndent()

        val service = AmazonDirectService()
        val parsed = service.parseSearchHtml(sampleHtml, "boardgames")

        assertEquals(1, parsed.size)
        val item = parsed.first()
        assertEquals("B00U26V4VQ", item.asin)
        assertEquals("Catan Board Game 5th Edition", item.title)
        assertEquals(2997, item.currentPriceCents)
        assertEquals(4999, item.listPriceCents)
        assertNotNull(item.rating)
        assertEquals(14210, item.reviewCount)
        assertEquals("Limited time deal", item.dealBadge)
    }

    @Test
    fun `google AI mode parser ignores echoed prompt template and parses real JSON answer`() {
        val pageText = """
            Search: Amazon US price history for ASIN B00U26V4VQ (Catan, $29.97). Reply ONLY with valid JSON using real USD numbers (> 0): {"asin":"B00U26V4VQ","averagePriceUsd":0,"lowestPriceUsd":0,"highestPriceUsd":0,"summary":"1 sentence"}
            AI Mode
            Here is the price history:
            ```json
            {
              "asin": "B00U26V4VQ",
              "averagePriceUsd": 44.50,
              "lowestPriceUsd": 24.99,
              "highestPriceUsd": 54.99,
              "summary": "Typically sells around $44.50; current price is near the 52-week low."
            }
            ```
        """.trimIndent()

        val parsed = GoogleAiModeParser.parseFromPageText(pageText, "B00U26V4VQ")
        assertNotNull(parsed)
        assertEquals("B00U26V4VQ", parsed!!.asin)
        assertEquals(4450, parsed.averagePriceCents)
        assertEquals(2499, parsed.lowestPriceCents)
        assertEquals(5499, parsed.highestPriceCents)
    }

    @Test
    fun `google AI mode parser falls back to labeled USD text when JSON omitted`() {
        val pageText = """
            Reply ONLY with valid JSON using real USD numbers (> 0): {"asin":"B00U26V4VQ","averagePriceUsd":0,"lowestPriceUsd":0,"highestPriceUsd":0,"summary":"1 sentence"}
            AI Mode Answer:
            Average price: $46.25
            Lowest price: $27.50
            Highest price: $59.99
        """.trimIndent()

        val parsed = GoogleAiModeParser.parseFromPageText(pageText, "B00U26V4VQ")
        assertNotNull(parsed)
        assertEquals(4625, parsed!!.averagePriceCents)
        assertEquals(2750, parsed.lowestPriceCents)
        assertEquals(5999, parsed.highestPriceCents)
    }

    @Test
    fun `discount verifier sets aiSearchVerified and isVerifiedByAnySource when AI history confirms deal`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2997,
            listPriceCents = 5500,
            amazonTypicalPriceCents = null,
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            aiAvgCents = 4450,
            aiLowCents = 2499,
            aiHighCents = 5499,
        )

        assertEquals(true, analysis.aiSearchVerified)
        assertTrue(analysis.isVerifiedByAnySource)
        assertTrue(analysis.meetsThreshold)
    }
}
