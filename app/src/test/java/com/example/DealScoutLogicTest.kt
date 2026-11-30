package com.example

import com.example.data.local.PriceSnapshotEntity
import com.example.data.remote.AmazonDirectService
import com.example.data.remote.CamelCamelCamelService
import com.example.domain.AmazonAppNavigator
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `discount verifier detects genuine deal and all time low`() {
        val snapshots = listOf(
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4500, listPriceCents = 5500, recordedAtMs = 1L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4400, listPriceCents = 5500, recordedAtMs = 2L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4600, listPriceCents = 5500, recordedAtMs = 3L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 2999, listPriceCents = 5500, recordedAtMs = 4L, source = "AMAZON"),
        )

        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2999,
            listPriceCents = 5500,
            amazonTypicalPriceCents = 4500,
            snapshots = snapshots,
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
        )

        assertTrue(analysis.meetsThreshold)
        assertEquals(VerificationStatus.ALL_TIME_LOW, analysis.status)
        assertTrue(analysis.genuineDiscountPercent >= 25)
    }

    @Test
    fun `discount verifier catches inflated list price fake sale`() {
        val snapshots = listOf(
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 3000, listPriceCents = 6000, recordedAtMs = 1L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 3100, listPriceCents = 6000, recordedAtMs = 2L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 2950, listPriceCents = 6000, recordedAtMs = 3L, source = "AMAZON"),
            PriceSnapshotEntity(asin = "B00TEST123", priceCents = 2900, listPriceCents = 6000, recordedAtMs = 4L, source = "AMAZON"),
        )

        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2900,
            listPriceCents = 6000,
            amazonTypicalPriceCents = null,
            snapshots = snapshots,
            minDiscountPercent = 30,
            verifyAgainstHistory = true,
        )

        assertFalse(analysis.meetsThreshold)
        assertEquals(VerificationStatus.INFLATED_LIST_PRICE, analysis.status)
        assertTrue(analysis.claimedDiscountPercent >= 50)
        assertTrue(analysis.genuineDiscountPercent < 10)
    }

    @Test
    fun `discount verifier uses CamelCamelCamel history on first check`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2699,
            listPriceCents = 5999,
            amazonTypicalPriceCents = 4499,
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
        assertEquals("CamelCamelCamel", analysis.historySourceLabel)
        assertEquals(40, analysis.genuineDiscountPercent)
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
    fun `camel top drops rss parser extracts matching board game deals`() {
        val rss = """
            <rss><channel>
              <item>
                <title><![CDATA[Azul Board Game - $19.99 (50% off)]]></title>
                <link>https://camelcamelcamel.com/product/B077MZ2MPW</link>
                <description><![CDATA[<img src="https://m.media-amazon.com/images/I/azul.jpg" /> Price dropped from $39.99 to $19.99]]></description>
              </item>
              <item>
                <title><![CDATA[USB-C Cable - $7.99 (30% off)]]></title>
                <link>https://camelcamelcamel.com/product/B01GGKYKQM</link>
                <description><![CDATA[Price dropped from $11.99 to $7.99]]></description>
              </item>
            </channel></rss>
        """.trimIndent()

        val camel = CamelCamelCamelService(AmazonDirectService.defaultOkHttpClient())
        val drops = camel.parseTopDropsRss(rss, "board game")

        assertEquals(1, drops.size)
        assertEquals("B077MZ2MPW", drops.first().asin)
        assertEquals(1999, drops.first().currentPriceCents)
        assertEquals(3999, drops.first().averagePriceCents)
        assertEquals(50, drops.first().dropPercent)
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
        val parsed = service.parseSearchHtml(sampleHtml, "board games")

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
}
