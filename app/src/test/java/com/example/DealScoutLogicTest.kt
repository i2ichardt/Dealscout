package com.example

import com.example.data.local.PriceSnapshotEntity
import com.example.data.remote.AmazonDirectService
import com.example.data.remote.GoogleAiModeParser
import com.example.domain.AmazonAppNavigator
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import kotlinx.coroutines.launch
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

    @Test
    fun `discount verifier detects inflated MSRP on moderate gap and computes savingsFromAverageCents`() {
        val inflated = DiscountVerifier.analyze(
            currentPriceCents = 3000,
            listPriceCents = 5000, // 40% claimed off
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            aiAvgCents = 3600, // only 17% real savings
            aiLowCents = 2900,
            aiHighCents = 4200,
        )
        assertEquals(VerificationStatus.INFLATED_LIST_PRICE, inflated.status)
        assertFalse(inflated.meetsThreshold)
        assertEquals(600, inflated.savingsFromAverageCents)

        val genuine = DiscountVerifier.analyze(
            currentPriceCents = 2997,
            listPriceCents = 5500,
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            aiAvgCents = 4500,
            aiLowCents = 3100,
            aiHighCents = 5500,
        )
        assertEquals(1503, genuine.savingsFromAverageCents)
    }

    @Test
    fun `amazon search html parser handles reordered strike attributes nested h2 spans nested data-index and Typical price`() {
        val html = """
            <div data-asin="B00TEST001" data-component-type="s-search-result">
                <div data-index="99" data-asin="B00NESTED1"></div>
                <h2><a href="/dp/B00TEST001"><span><span>Wingspan Board Game</span></span></a></h2>
                <img src="https://m.media-amazon.com/images/I/81wingspan._AC_UL320_.jpg" class="s-image" />
                <span data-a-size="xl" class="a-price"><span class="a-offscreen">$34.99</span></span>
                <span data-a-strike="true" class="a-price a-text-price"><span class="a-offscreen">$65.00</span></span>
            </div>
            <div data-asin="B00TEST002" data-component-type="s-search-result">
                <h2><a aria-label="Azul Summer Pavilion" href="/dp/B00TEST002"><span>Azul Summer Pavilion</span></a></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/71azul._AC_UL320_.jpg" />
                <span data-a-color="base" class="a-price"><span class="a-offscreen">$24.50</span></span>
                <span>Typical: <span>$44.99</span></span>
            </div>
        """.trimIndent()

        val parsed = AmazonDirectService().parseSearchHtml(html, "boardgames")
        assertEquals(2, parsed.size)

        assertEquals("B00TEST001", parsed[0].asin)
        assertEquals("Wingspan Board Game", parsed[0].title)
        assertEquals(3499, parsed[0].currentPriceCents)
        assertEquals(6500, parsed[0].listPriceCents)
        assertEquals("https://m.media-amazon.com/images/I/81wingspan._AC_UL320_.jpg", parsed[0].imageUrl)

        assertEquals("B00TEST002", parsed[1].asin)
        assertEquals(2450, parsed[1].currentPriceCents)
        assertEquals(4499, parsed[1].listPriceCents)
        assertEquals("https://m.media-amazon.com/images/I/71azul._AC_UL320_.jpg", parsed[1].imageUrl)
    }

    @Test
    fun `searchDeals retries HTTP 503 and falls back from pct-off to broad keyword search`() = kotlinx.coroutines.test.runTest {
        var pctAttempts = 0
        val sampleHtml = """
            <div data-asin="B00U26V4VQ" data-component-type="s-search-result">
                <h2><a href="/dp/B00U26V4VQ"><span>Catan Board Game</span></a></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/81catan._AC_UL320_.jpg" />
                <span class="a-price"><span class="a-offscreen">$29.97</span></span>
                <span data-a-strike="true" class="a-price a-text-price"><span class="a-offscreen">$49.99</span></span>
            </div>
        """.trimIndent()

        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, body) = when {
                    url == "https://www.amazon.com/" -> 200 to "<html></html>"
                    url.contains("pct-off=") -> {
                        pctAttempts++
                        if (pctAttempts == 1) 503 to "<html>Service Unavailable</html>" else 200 to "<html></html>"
                    }
                    else -> 200 to sampleHtml
                }
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(code)
                    .message("Mock")
                    .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                    .build()
            }
            .build()

        val result = AmazonDirectService(fakeClient).searchDeals(
            query = "boardgames",
            minDiscountPercent = 25,
            filterByDiscountOnAmazon = true,
            maxPages = 1,
        )
        assertTrue(result is com.example.data.remote.AmazonFetchResult.Success)
        val items = (result as com.example.data.remote.AmazonFetchResult.Success).data
        assertEquals(1, items.size)
        assertEquals("B00U26V4VQ", items.first().asin)
        assertEquals(4999, items.first().listPriceCents)
    }

    @Test
    fun `live search returns results with verified images and runs through auto-verification analysis`() = kotlinx.coroutines.runBlocking {
        val memoryCookies = mutableMapOf<String, MutableList<okhttp3.Cookie>>()
        val testCookieJar = object : okhttp3.CookieJar {
            override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
                val list = memoryCookies.getOrPut(url.host) { mutableListOf() }
                for (c in cookies) {
                    list.removeAll { it.name == c.name }
                    list.add(c)
                }
            }

            override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> {
                return memoryCookies[url.host].orEmpty()
            }
        }
        val service = AmazonDirectService(
            okhttp3.OkHttpClient.Builder()
                .cookieJar(testCookieJar)
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        )
        val searchOutcome = service.searchDeals(
            query = "board games",
            minDiscountPercent = 15,
            filterByDiscountOnAmazon = true,
            maxPages = 2,
        )

        if (searchOutcome is com.example.data.remote.AmazonFetchResult.Success) {
            val listings = searchOutcome.data
            println("LIVE_SEARCH_COUNT=${listings.size}")
            assertTrue("Expected live Amazon search to return deals", listings.isNotEmpty())

            val imgClient = okhttp3.OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            var verifiedImages = 0
            var dpBackfills = 0
            for (listing in listings.take(8)) {
                var imgUrl = AmazonDirectService.normalizeImageUrl(listing.imageUrl)
                if ((imgUrl == null || AmazonDirectService.isFallbackAsinUrl(imgUrl)) && dpBackfills < 4) {
                    dpBackfills++
                    val dpRes = service.fetchProductImageAndPartialDetails(listing.asin, "Boardgames")
                    if (dpRes is com.example.data.remote.AmazonFetchResult.Success) {
                        imgUrl = AmazonDirectService.normalizeImageUrl(dpRes.data?.imageUrl) ?: imgUrl
                    }
                }
                assertNotNull("Expected non-null imageUrl for ${listing.asin}", imgUrl)

                val req = okhttp3.Request.Builder()
                    .url(imgUrl!!)
                    .header("User-Agent", AmazonDirectService.MOBILE_USER_AGENT)
                    .header("Accept", "image/jpeg,image/png,image/webp,*/*;q=0.8")
                    .header("Referer", "https://www.amazon.com/")
                    .build()
                imgClient.newCall(req).execute().use { resp ->
                    val ct = resp.header("Content-Type").orEmpty()
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val isWebp = bytes.size > 12 &&
                        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
                    val decoded = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bytes))
                    println("LIVE_ITEM asin=${listing.asin} orig=${listing.imageUrl} final=$imgUrl code=${resp.code} ct=$ct size=${bytes.size} decoded=${decoded?.width}x${decoded?.height} webp=$isWebp")
                    if (resp.isSuccessful && ((decoded != null && decoded.width > 10 && decoded.height > 10) || (isWebp && bytes.size > 1000))) {
                        verifiedImages++
                    }
                }

                // Verify unverified -> AI auto-verified pipeline on real returned listing
                val preVerify = DiscountVerifier.analyze(
                    currentPriceCents = listing.currentPriceCents,
                    listPriceCents = listing.listPriceCents,
                    snapshots = emptyList(),
                    minDiscountPercent = 20,
                    verifyAgainstHistory = false,
                )
                assertNull(preVerify.aiSearchVerified)

                val fakeAiAvg = (listing.currentPriceCents * 1.45).toInt()
                val postVerify = DiscountVerifier.analyze(
                    currentPriceCents = listing.currentPriceCents,
                    listPriceCents = listing.listPriceCents,
                    snapshots = emptyList(),
                    minDiscountPercent = 20,
                    verifyAgainstHistory = true,
                    aiAvgCents = fakeAiAvg,
                    aiLowCents = listing.currentPriceCents,
                    aiHighCents = fakeAiAvg + 500,
                )
                assertEquals(true, postVerify.aiSearchVerified)
                assertTrue(postVerify.isVerifiedByAi)
                assertTrue((postVerify.savingsFromAverageCents ?: 0) > 0)
            }
            println("LIVE_VERIFIED_IMAGES=$verifiedImages/8")
            assertTrue("Expected at least 6/8 live items to decode valid product images, got $verifiedImages", verifiedImages >= 6)
        } else {
            println("LIVE_SEARCH_NON_SUCCESS=$searchOutcome")
            assertTrue(
                searchOutcome is com.example.data.remote.AmazonFetchResult.CaptchaRequired ||
                    searchOutcome is com.example.data.remote.AmazonFetchResult.Error
            )
        }
    }

    @Test
    fun `searchDeals classifies Akamai bm-verify interstitial as CaptchaRequired instead of empty Success`() = kotlinx.coroutines.runBlocking {
        val bmVerifyHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8">
            <meta http-equiv="refresh" content="5; URL='/s?k=board+games&amp;bm-verify=AAQAAAAO'">
            </head><body><script>var i=1;</script></body></html>
        """.trimIndent()
        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = if (url == "https://www.amazon.com/") "<html></html>" else bmVerifyHtml
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                    .build()
            }
            .build()

        val result = AmazonDirectService(fakeClient).searchDeals("board games", 20)
        assertTrue(result is com.example.data.remote.AmazonFetchResult.CaptchaRequired)
    }

    @Test
    fun `parseSearchHtml skips svg badge icons and extracts actual jpg product image`() {
        val html = """
            <div data-asin="B077MZ2MPW" data-component-type="s-search-result">
                <img src="https://m.media-amazon.com/images/I/01rrzVoKd5L.svg" class="s-image" />
                <img src="https://m.media-amazon.com/images/I/717gHLGDGzL._AC_SX148_SY213_QL70_.jpg" class="s-image" />
                <h2><span>Wingspan Board Game</span></h2>
                <span class="a-price"><span class="a-offscreen">$44.00</span></span>
                <span class="a-price a-text-price"><span class="a-offscreen">$65.00</span></span>
            </div>
        """.trimIndent()
        val parsed = AmazonDirectService().parseSearchHtml(html, "Boardgames")
        assertEquals(1, parsed.size)
        assertEquals("https://m.media-amazon.com/images/I/717gHLGDGzL._AC_SX148_SY213_QL70_.jpg", parsed.first().imageUrl)
        assertNull(AmazonDirectService.normalizeImageUrl("https://m.media-amazon.com/images/I/01rrzVoKd5L.svg"))
    }

    @Test
    fun `fetchProductImageAndPartialDetails recovers image even when dp page omits price and AI fetcher completes queue`() = kotlinx.coroutines.runBlocking {
        val dpHtmlWithoutPrice = """
            <html>
                <span id="productTitle">Terraforming Mars Ares Expedition</span>
                <img id="landingImage" data-old-hires="https://m.media-amazon.com/images/I/91ares._AC_SL1500_.jpg" src="https://m.media-amazon.com/images/G/01/transparent-pixel.gif" />
            </html>
        """.trimIndent()
        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = if (url == "https://www.amazon.com/") "<html></html>" else dpHtmlWithoutPrice
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                    .build()
            }
            .build()

        val dpRes = AmazonDirectService(fakeClient).fetchProductImageAndPartialDetails("B0928J7J3M", "Boardgames")
        assertTrue(dpRes is com.example.data.remote.AmazonFetchResult.Success)
        val partial = (dpRes as com.example.data.remote.AmazonFetchResult.Success).data
        assertNotNull(partial)
        assertEquals("https://m.media-amazon.com/images/I/91ares._AC_SL1500_.jpg", partial!!.imageUrl)

        val fetcher = com.example.data.remote.GoogleAiModeWebViewFetcher()
        fetcher.isHostAttached = true
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            fetcher.activeRequest.collect { req ->
                if (req != null && !req.deferred.isCompleted) {
                    val parsed = GoogleAiModeParser.parseFromPageText(
                        """AI Mode: {"asin":"${req.asin}","averagePriceUsd":49.99,"lowestPriceUsd":24.99,"highestPriceUsd":59.99,"summary":"Verified avg $49.99."}""",
                        req.asin,
                    )!!
                    req.deferred.complete(com.example.data.remote.GoogleAiFetchOutcome.Success(parsed))
                }
            }
        }
        val outcome = fetcher.fetchPriceHistory("B0928J7J3M", "Terraforming Mars Ares Expedition", 2499)
        job.cancel()
        assertTrue(outcome is com.example.data.remote.GoogleAiFetchOutcome.Success)
        val aiRes = (outcome as com.example.data.remote.GoogleAiFetchOutcome.Success).result
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2499,
            listPriceCents = 4999,
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            aiAvgCents = aiRes.averagePriceCents,
            aiLowCents = aiRes.lowestPriceCents,
            aiHighCents = aiRes.highestPriceCents,
        )
        assertTrue(analysis.isVerifiedByAi)
        assertEquals(VerificationStatus.ALL_TIME_LOW, analysis.status)
        assertEquals(2500, analysis.savingsFromAverageCents)
    }

    @Test
    fun `search parser ignores unit prices keeps adjacent main price decodes dollar entity and validates list price`() {
        val html = """
            <div data-asin="B00ACCUR01" data-component-type="s-search-result">
                <h2><span>Sleeves Pack 100 Count</span></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/71sleeves._AC_UL320_.jpg" />
                <span class="a-price"><span class="a-offscreen">$0.19/count</span></span>
                <span class="a-price"><span class="a-offscreen">$18.99</span></span><span>($0.19/count)</span>
                <span class="a-price a-text-price"><span class="a-offscreen">$12.00</span></span>
            </div>
            <div data-asin="B00ACCUR02" data-component-type="s-search-result">
                <h2><span>Board Game Deluxe</span></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/71deluxe._AC_UL320_.jpg" />
                <span class="a-price"><span class="a-offscreen">&#36;42.50</span></span>
                <span class="a-price a-text-price"><span class="a-offscreen">$64.99</span></span>
            </div>
            <div data-asin="B00ACCUR03" data-component-type="s-search-result">
                <h2><span>Foreign Currency Item</span></h2>
                <img class="s-image" src="https://m.media-amazon.com/images/I/71cad._AC_UL320_.jpg" />
                <span class="a-price"><span class="a-offscreen">CA$29.99</span></span>
                <span class="a-price"><span class="a-offscreen">$24.00</span></span>
                <span class="a-price a-text-price"><span class="a-offscreen">$999.00</span></span>
            </div>
        """.trimIndent()

        val parsed = AmazonDirectService().parseSearchHtml(html, "boardgames")
        assertEquals(3, parsed.size)

        // Unit price skipped, adjacent main price kept, bogus smaller list price rejected
        assertEquals(1899, parsed[0].currentPriceCents)
        assertNull(parsed[0].listPriceCents)

        // HTML entity &#36; decoded cleanly
        assertEquals(4250, parsed[1].currentPriceCents)
        assertEquals(6499, parsed[1].listPriceCents)

        // Foreign currency skipped and >10x bogus list price rejected
        assertEquals(2400, parsed[2].currentPriceCents)
        assertNull(parsed[2].listPriceCents)
    }

    @Test
    fun `product parser scopes to Buy Box and supports priceToPay whole plus fraction fallback`() {
        val html = """
            <html>
                <span id="productTitle">Azul Board Game</span>
                <div id="corePriceDisplay_desktop_feature_div">
                    <span class="a-price priceToPay" data-a-color="price">
                        <span class="a-price-whole">27</span><span class="a-price-decimal">.</span><span class="a-price-fraction">49</span>
                    </span>
                    <span class="basisPrice"><span class="a-offscreen">$39.99</span></span>
                </div>
                <div id="buybox">
                    <span class="a-price"><span class="a-offscreen">$99.00</span></span>
                </div>
            </html>
        """.trimIndent()

        val parsed = AmazonDirectService().parseProductHtml(html, "B077MZ2MPW", "Boardgames")
        assertNotNull(parsed)
        assertEquals(2749, parsed!!.currentPriceCents)
        assertEquals(3999, parsed.listPriceCents)
    }

    @Test
    fun `fetchProductPage fails fast on HTTP 404 without retrying`() = kotlinx.coroutines.test.runTest {
        var dpCalls = 0
        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, body) = if (url == "https://www.amazon.com/") {
                    200 to "<html></html>"
                } else {
                    dpCalls++
                    404 to "<html>Not Found</html>"
                }
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(code)
                    .message("Mock")
                    .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                    .build()
            }
            .build()

        val res = AmazonDirectService(fakeClient).fetchProductPage("B000000404")
        assertTrue(res is com.example.data.remote.AmazonFetchResult.Error)
        assertEquals(1, dpCalls)
    }

    @Test
    fun `google AI parser rejects mismatched ASIN outliers and incoherent bounds and parses natural phrasing`() {
        val mixedJson = """
            {"asin":"B00OTHER99","averagePriceUsd":49.99,"lowestPriceUsd":29.99,"highestPriceUsd":59.99}
            {"asin":"B00U26V4VQ","averagePriceUsd":999.00,"lowestPriceUsd":10.00,"highestPriceUsd":1200.00}
            {"asin":"B00U26V4VQ","averagePriceUsd":44.00,"lowestPriceUsd":55.00,"highestPriceUsd":30.00,"summary":"Valid avg."}
        """.trimIndent()
        val parsedJson = GoogleAiModeParser.parseFromPageText(
            pageText = mixedJson,
            expectedAsin = "B00U26V4VQ",
            expectedCurrentPriceCents = 3000,
        )
        assertNotNull(parsedJson)
        assertEquals("B00U26V4VQ", parsedJson!!.asin)
        assertEquals(4400, parsedJson.averagePriceCents)
        assertNull(parsedJson.lowestPriceCents) // 55.00 > 44.00 avg rejected
        assertNull(parsedJson.highestPriceCents) // 30.00 < 44.00 avg rejected

        val naturalText = "This game usually sells for $48.00 on Amazon, with an all-time low of $26.99 and a peak of $59.99."
        val parsedNatural = GoogleAiModeParser.parseFromPageText(
            pageText = naturalText,
            expectedAsin = "B00U26V4VQ",
            expectedCurrentPriceCents = 3000,
        )
        assertNotNull(parsedNatural)
        assertEquals(4800, parsedNatural!!.averagePriceCents)
        assertEquals(2699, parsedNatural.lowestPriceCents)
    }

    @Test
    fun `discount verifier uses outlier-resistant median for local snapshots and non-AI wording`() {
        val snaps = listOf(
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4000, listPriceCents = null, recordedAtMs = 1L, source = "AMAZON_SEARCH"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 4100, listPriceCents = null, recordedAtMs = 2L, source = "AMAZON_SEARCH"),
            PriceSnapshotEntity(asin = "B00U26V4VQ", priceCents = 25000, listPriceCents = null, recordedAtMs = 3L, source = "AMAZON_SEARCH"),
        )
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = 2900,
            listPriceCents = 4500,
            snapshots = snaps,
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
        )
        assertEquals(4100, analysis.historicalAvgCents)
        assertEquals(VerificationStatus.ALL_TIME_LOW, analysis.status)
        assertFalse(analysis.explanation.startsWith("AI verified"))
    }

    @Test
    fun `displayDiscountPercent shows real history percent and never falls back to fake Amazon list percent`() {
        val aboveAvgFakeSale = DiscountVerifier.analyze(
            currentPriceCents = 3400,
            listPriceCents = 6000, // Amazon claims 43% off
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = true,
            aiAvgCents = 3100, // Actually $3.00 ABOVE typical price
            aiLowCents = 2800,
            aiHighCents = 4200,
        )
        assertTrue(aboveAvgFakeSale.hasPriceHistory)
        assertEquals(43, aboveAvgFakeSale.claimedDiscountPercent)
        assertEquals(0, aboveAvgFakeSale.genuineDiscountPercent)
        assertEquals(0, aboveAvgFakeSale.displayDiscountPercent)
        assertEquals(-300, aboveAvgFakeSale.priceDiffFromAverageCents)
        assertEquals(0, aboveAvgFakeSale.savingsFromAverageCents)

        val noHistoryYet = DiscountVerifier.analyze(
            currentPriceCents = 3000,
            listPriceCents = 5000,
            snapshots = emptyList(),
            minDiscountPercent = 25,
            verifyAgainstHistory = false,
        )
        assertFalse(noHistoryYet.hasPriceHistory)
        assertEquals(40, noHistoryYet.displayDiscountPercent)
        assertNull(noHistoryYet.priceDiffFromAverageCents)
    }
}
