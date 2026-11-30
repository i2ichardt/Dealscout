package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.data.remote.AmazonDirectService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("DealScout", appName)
  }

  @Test
  fun `coil image loader fetches and decodes real amazon product image`() = runBlocking {
    val app = ApplicationProvider.getApplicationContext<DealScoutApplication>()
    val imageLoader = app.newImageLoader()
    val imageUrl = AmazonDirectService.asinFallbackImageUrl("B00U26V4VQ")!!

    val request = ImageRequest.Builder(app)
      .data(imageUrl)
      .allowHardware(false)
      .build()

    val result = imageLoader.execute(request)
    assertTrue("Expected Coil SuccessResult, got $result", result is SuccessResult)
    val success = result as SuccessResult
    assertTrue("Expected decoded drawable width > 10px, got ${success.drawable.intrinsicWidth}", success.drawable.intrinsicWidth > 10)
    assertTrue("Expected decoded drawable height > 10px, got ${success.drawable.intrinsicHeight}", success.drawable.intrinsicHeight > 10)
  }
}
