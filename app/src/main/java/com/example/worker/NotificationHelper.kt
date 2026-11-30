package com.example.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.AmazonAppNavigator
import com.example.domain.DiscountVerifier

class NotificationHelper(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "deal_alerts"
        private const val AMAZON_SHOPPING_PACKAGE = "com.amazon.mShop.android.shopping"
    }

    fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notification_channel_desc)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun postDealAlertNotification(
        asin: String,
        title: String,
        currentPriceCents: Int,
        historicalAvgCents: Int,
        discountPercent: Int,
        statusLabel: String,
    ) {
        if (!hasNotificationPermission()) return
        ensureNotificationChannel()

        val productUri = Uri.parse(AmazonAppNavigator.buildProductUrl(asin))
        val amazonIntent = Intent(Intent.ACTION_VIEW, productUri).apply {
            setPackage(AMAZON_SHOPPING_PACKAGE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val canResolveAmazonApp = amazonIntent.resolveActivity(context.packageManager) != null
        val directAmazonIntent = if (canResolveAmazonApp) {
            amazonIntent
        } else {
            Intent(Intent.ACTION_VIEW, productUri).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        }

        val amazonPendingIntent = PendingIntent.getActivity(
            context,
            asin.hashCode(),
            directAmazonIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val appPendingIntent = PendingIntent.getActivity(
            context,
            asin.hashCode() + 1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val currentFormatted = DiscountVerifier.formatPrice(currentPriceCents)
        val avgFormatted = DiscountVerifier.formatPrice(historicalAvgCents)
        val contentTitle = "$discountPercent% Off ($statusLabel): $currentFormatted"
        val contentText = "$title (Hist. Avg $avgFormatted) — Tap to open Amazon"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(amazonPendingIntent)
            .addAction(0, context.getString(R.string.open_in_amazon), amazonPendingIntent)
            .addAction(0, context.getString(R.string.view_price_history), appPendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(asin.hashCode(), notification)
    }
}
