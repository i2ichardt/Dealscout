package com.example.domain

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

object AmazonAppNavigator {

    private const val AMAZON_SHOPPING_PACKAGE = "com.amazon.mShop.android.shopping"

    fun buildProductUrl(asin: String): String {
        val cleanAsin = asin.trim().uppercase()
        return "https://www.amazon.com/dp/$cleanAsin"
    }

    fun openAmazonProduct(
        context: Context,
        asin: String,
        preferAmazonApp: Boolean = true,
    ) {
        val productUri = Uri.parse(buildProductUrl(asin))
        val isActivityContext = context is android.app.Activity

        if (preferAmazonApp) {
            val appIntent = Intent(Intent.ACTION_VIEW, productUri).apply {
                setPackage(AMAZON_SHOPPING_PACKAGE)
                if (!isActivityContext) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(appIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to standard browser/app-link chooser below
            }
        }

        val fallbackIntent = Intent(Intent.ACTION_VIEW, productUri).apply {
            if (!isActivityContext) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(fallbackIntent)
        } catch (_: ActivityNotFoundException) {
            // No browser or Amazon app installed
        }
    }

    fun extractAsin(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        val plainAsinRegex = Regex("^[A-Za-z0-9]{10}$")
        if (plainAsinRegex.matches(trimmed)) {
            return trimmed.uppercase()
        }

        val urlAsinRegex = Regex(
            pattern = "(?:/dp/|/gp/product/|/gp/aw/d/|/ASIN/|asin=)([A-Za-z0-9]{10})",
            option = RegexOption.IGNORE_CASE,
        )
        return urlAsinRegex.find(trimmed)?.groupValues?.getOrNull(1)?.uppercase()
    }
}
