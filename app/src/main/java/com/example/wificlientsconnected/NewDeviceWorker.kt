package com.example.wificlientsconnected

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.lastOrNull
import java.util.concurrent.TimeUnit

/** Periodically scans the Wi-Fi network and notifies about devices not seen before. */
class NewDeviceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val scanner = NetworkScanner(applicationContext)
        if (!scanner.isOnWifi()) return Result.success()
        val devices = scanner.scan().lastOrNull() ?: return Result.success()
        val newDevices = KnownDevices(applicationContext).record(devices)
        newDevices.forEach { notify(applicationContext, it) }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "new_device_scan"
        private const val CHANNEL_ID = "new_devices"

        fun schedule(context: Context) {
            // 15 minutes is the minimum interval WorkManager allows.
            val request = PeriodicWorkRequestBuilder<NewDeviceWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        fun hasNotificationPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

        private fun notify(context: Context, device: Device) {
            if (!hasNotificationPermission(context)) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "New devices", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val title = device.hostname ?: "Unknown device"
            val text = listOfNotNull(device.ip, device.vendor).joinToString(" · ")
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("New device on your Wi-Fi")
                .setContentText("$title ($text)")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(device.key.hashCode(), notification)
        }
    }
}
