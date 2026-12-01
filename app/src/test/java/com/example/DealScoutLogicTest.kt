package com.example

import com.example.data.local.PriceSnapshotEntity
import com.example.data.remote.AmazonDirectService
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
    fun `discount verifier verifies genuine deal using Google AI Search price history`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2997,
            listPriceCents = 5500,
            snapshots = listOf(
                PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 2997, listPriceCents = 5500, recordedAtMs = 1L, source = "AMAZON_SEARCH"),
            ),
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            aiAvgCents = 4500,
            aiLowCents = 3100,
            aiHighCents = 5500,
        )

        assertTrue(analysis.meetsThreshold)
        assertEquals(VerificationStatus.ALL_TIME_LOW, analysis.status)
        assertEquals(true, analysis.aiSearchVerified)
        assertTrue(analysis.isVerifiedByAi)
    }

    @Test
    fun `discount verifier detects inflated MSRP when AI Search average shows no real drop`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2900,
            listPriceCents = 6000,
            snapshots = emptyList(),
            minDiscountPercent = 30,
            verifyAgainstHistory = true,
            aiAvgCents = 3099,
            aiLowCents = 2850,
            aiHighCents = 4500,
        )

        assertFalse(analysis.meetsThreshold)
        assertEquals(VerificationStatus.INFLATED_LIST_PRICE, analysis.status)
        assertEquals(false, analysis.aiSearchVerified)
        assertFalse(analysis.isVerifiedByAi)
    }

    @Test
    fun `discount verifier marks unverified deal with null aiSearchVerified when AI not run`() {
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2999,
            listPriceCents = 4999,
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = false,
        )

        assertEquals(VerificationStatus.TRACKING_BASELINE, analysis.status)
        assertEquals(40, analysis.claimedDiscountPercent)
        assertNull(analysis.aiSearchVerified)
        assertFalse(analysis.isVerifiedByAi)
        assertTrue(analysis.meetsThreshold)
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
    fun `amazon search html parser extracts lazy-loaded image when src is before class or uses data-src and srcset`() {
        val sampleHtml = """
            <div data-component-type="s-search-result" data-index="0" data-asin="B000000001">
                <h2><a href="/dp/B000000001"><span>Item One Game</span></a></h2>
                <img src="https://m.media-amazon.com/images/I/71first._AC_UL320_.jpg" class="s-image" />
                <span class="a-price"><span class="a-offscreen">$19.99</span></span>
            </div>
            <div data-index="1" data-asin="B000000002">
                <h2><a href="/dp/B000000002"><span>Item Two Expansion</span></a></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/G/01/transparent-pixel.gif" data-src="//m.media-amazon.com/images/I/81second._AC_UL480_.jpg" />
                <span class="a-price"><span class="a-offscreen">$24.50</span></span>
            </div>
        """.trimIndent()

        val parsed = AmazonDirectService().parseSearchHtml(sampleHtml, "boardgames")
        assertEquals(2, parsed.size)
        assertEquals("https://m.media-amazon.com/images/I/71first._AC_UL320_.jpg", parsed[0].imageUrl)
        assertEquals("https://m.media-amazon.com/images/I/81second._AC_UL480_.jpg", parsed[1].imageUrl)
    }

    @Test
    fun `amazon product html parser extracts mobile main-image and escaped hiRes JSON`() {
        val mobileHtml = """
            <html>
                <span id="productTitle">Wingspan Board Game</span>
                <img alt="Wingspan" src="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"
                     data-a-dynamic-image="{&quot;https://m.media-amazon.com/images/I/91wingspan._AC_SX679_.jpg&quot;:[679,679]}"
                     id="main-image" class="a-dynamic-image" />
                <span class="a-price priceToPay"><span class="a-offscreen">$39.00</span></span>
            </html>
        """.trimIndent()

        val parsed = AmazonDirectService().parseProductHtml(mobileHtml, "B07YQ641NQ", "Board Games")
        assertNotNull(parsed)
        assertEquals("https://m.media-amazon.com/images/I/91wingspan._AC_SX679_.jpg", parsed!!.imageUrl)
    }

    @Test
    fun `deals sort cleanly by largest displayDiscountPercent on top`() {
        val lowDiscount = DiscountVerifier.analyze(
            currentPriceCents = 4000,
            listPriceCents = 5000,
            snapshots = emptyList(),
            minDiscountPercent = 15,
            verifyAgainstHistory = false,
        )
        val highDiscount = DiscountVerifier.analyze(
            currentPriceCents = 2500,
            listPriceCents = 5000,
            snapshots = emptyList(),
            minDiscountPercent = 15,
            verifyAgainstHistory = false,
        )

        val sorted = listOf(lowDiscount, highDiscount).sortedByDescending { it.displayDiscountPercent }
        assertEquals(50, sorted.first().displayDiscountPercent)
        assertEquals(20, sorted.last().displayDiscountPercent)
    }

    @Test
    fun `amazon search and product parsers handle picture srcset W-prefix sprites and ASIN CDN fallback`() {
        val sampleHtml = """
            <div data-asin="B00U26V4VQ" data-component-type="s-search-result">
                <h2><a href="/dp/B00U26V4VQ"><span>Catan With Picture Tag</span></a></h2>
                <img src="https://m.media-amazon.com/images/S/sash/badge.png" />
                <picture>
                    <source srcset="https://m.media-amazon.com/images/W/MEDIAX_792452/images/I/81catan._AC_UL320_.jpg 1x, https://m.media-amazon.com/images/W/MEDIAX_792452/images/I/81catan._AC_UL640_.jpg 2x" />
                    <img src="https://m.media-amazon.com/images/G/01/transparent-pixel.gif" />
                </picture>
                <span class="a-price"><span class="a-offscreen">$29.97</span></span>
            </div>
            <div data-asin="B07YQ641NQ" data-index="1">
                <h2><a href="/dp/B07YQ641NQ"><span>Wingspan Card Missing Image Tag</span></a></h2>
                <span class="a-price"><span class="a-offscreen">$38.50</span></span>
            </div>
        """.trimIndent()

        val service = AmazonDirectService()
        val parsed = service.parseSearchHtml(sampleHtml, "boardgames")
        assertEquals(2, parsed.size)
        assertEquals("https://m.media-amazon.com/images/W/MEDIAX_792452/images/I/81catan._AC_UL640_.jpg", parsed[0].imageUrl)
        assertEquals("https://m.media-amazon.com/images/P/B07YQ641NQ.01._SCLZZZZZZZ_.jpg", parsed[1].imageUrl)

        val productMissingImgHtml = """
            <html>
                <span id="productTitle">Terraforming Mars</span>
                <span class="a-price priceToPay"><span class="a-offscreen">$42.00</span></span>
            </html>
        """.trimIndent()
        val productParsed = service.parseProductHtml(productMissingImgHtml, "B01GSYA4K2", "Board Games")
        assertNotNull(productParsed)
        assertEquals("https://m.media-amazon.com/images/P/B01GSYA4K2.01._SCLZZZZZZZ_.jpg", productParsed!!.imageUrl)
    }

    @Test
    fun `amazon ASIN fallback URLs retrieve valid JPEG product images over HTTP`() {
        val asins = listOf("B00U26V4VQ", "B07YQ641NQ", "B08N5WRWNW")
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        for (asin in asins) {
            val imageUrl = AmazonDirectService.asinFallbackImageUrl(asin)
            assertNotNull(imageUrl)
            val request = okhttp3.Request.Builder()
                .url(imageUrl!!)
                .header("User-Agent", AmazonDirectService.MOBILE_USER_AGENT)
                .header("Accept", "image/jpeg,image/png,image/webp,*/*;q=0.8")
                .header("Referer", "https://www.amazon.com/")
                .build()
            client.newCall(request).execute().use { resp ->
                assertEquals("Expected HTTP 200 for $asin", 200, resp.code)
                val contentType = resp.header("Content-Type").orEmpty()
                assertTrue("Expected JPEG content type for $asin, got $contentType", contentType.contains("image/jpeg"))
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                assertTrue("Expected non-trivial product image for $asin, got ${bytes.size} bytes", bytes.size > 1000)
                assertEquals(0xFF.toByte(), bytes[0])
                assertEquals(0xD8.toByte(), bytes[1])
                val decoded = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bytes))
                assertNotNull("Expected JPEG bytes to decode cleanly for $asin", decoded)
                assertTrue("Expected image width > 50px for $asin, got ${decoded!!.width}", decoded.width > 50)
                assertTrue("Expected image height > 50px for $asin, got ${decoded.height}", decoded.height > 50)
            }
        }
    }

    @Test
    fun `searchDeals paginates across multiple pages and extracts escaped or 1x1-id image URLs`() = kotlinx.coroutines.test.runTest {
        val requestedUrls = mutableListOf<String>()
        val page1Html = """
            <div data-asin="B000000001" data-component-type="s-search-result">
                <h2><a href="/dp/B000000001"><span>Page One Item</span></a></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/611x1AbCdEL._AC_UL320_.jpg" />
                <span class="a-price"><span class="a-offscreen">$19.99</span></span>
            </div>
        """.trimIndent()
        val page2Html = """
            <div data-asin="B000000002" data-component-type="s-search-result">
                <h2><a href="/dp/B000000002"><span>Page Two Item</span></a></h2>
                <script>var data={"img":"https:\u002F\u002Fm.media-amazon.com\u002Fimages\u002FI\u002F81pageTwo._AC_UL320_.jpg"};</script>
                <span class="a-price"><span class="a-offscreen">$29.99</span></span>
            </div>
        """.trimIndent()

        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls.add(url)
                val body = when {
                    url.contains("page=2") -> page2Html
                    url.contains("page=3") -> "<html></html>"
                    else -> page1Html
                }
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                    .build()
            }
            .build()

        val result = AmazonDirectService(fakeClient).searchDeals(
            query = "board games",
            minDiscountPercent = 20,
            filterByDiscountOnAmazon = true,
            maxPages = 3,
        )
        assertTrue(result is com.example.data.remote.AmazonFetchResult.Success)
        val items = (result as com.example.data.remote.AmazonFetchResult.Success).data
        assertEquals(2, items.size)
        assertEquals("https://m.media-amazon.com/images/I/611x1AbCdEL._AC_UL320_.jpg", items[0].imageUrl)
        assertEquals("https://m.media-amazon.com/images/I/81pageTwo._AC_UL320_.jpg", items[1].imageUrl)
        assertTrue(requestedUrls.any { it.contains("page=2") })
        assertTrue(requestedUrls.any { it.contains("page=3") })
    }

    @Test
    fun `ai queue state tracks active plus queued items and default max results is bounded`() {
        val emptyQueue = com.example.data.repository.AiQueueState()
        assertEquals(0, emptyQueue.totalPending)

        val activeQueue = com.example.data.repository.AiQueueState(
            activeAsin = "B00U26V4VQ",
            queuedAsins = setOf("B07YQ641NQ", "B08N5WRWNW"),
        )
        assertEquals(3, activeQueue.totalPending)

        val settings = com.example.data.local.UserSettings()
        assertEquals(25, settings.maxResultsPerQuery)
    }
}
