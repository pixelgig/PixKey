package com.pixelgig.pixkey

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.time.LocalDate
import java.util.concurrent.TimeUnit

const val ALERT_CHANNEL_ID = "pixkey_reminders"
const val ALERT_PERIODIC_WORK = "pixkey_expiry_alerts"

fun ensureAlertChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        val channel = NotificationChannel(ALERT_CHANNEL_ID, "Key reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Private reminders about saved keys. No provider names or secrets are shown."
        }
        manager.createNotificationChannel(channel)
    }
}

fun scheduleAlerts(context: Context, force: Boolean = false) {
    ensureAlertChannel(context)
    val request = PeriodicWorkRequestBuilder<ExpiryWorker>(6, TimeUnit.HOURS)
        .setInitialDelay(15, TimeUnit.MINUTES)
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        ALERT_PERIODIC_WORK,
        if (force) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
        request,
    )
}

fun rescheduleAlertsNow(context: Context) {
    // Used after rotation, deletion, time-zone change and app upgrade.
    scheduleAlerts(context, force = true)
}

fun postAlertNotification(context: Context, text: String, id: Int = 42) {
    ensureAlertChannel(context)
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (!manager.areNotificationsEnabled()) return
    if (!AppPrefs(context).notificationEnabled) return
    val intent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notification = android.app.Notification.Builder(context, ALERT_CHANNEL_ID)
        .setSmallIcon(com.pixelgig.pixkey.R.drawable.keymark)
        .setContentTitle("PixKey reminder")
        .setContentText(text)
        .setContentIntent(intent)
        .setAutoCancel(true)
        .build()
    runCatching { manager.notify(id, notification) }
}

fun sendTestReminder(context: Context) {
    postAlertNotification(context, "Test reminder. Open PixKey to review your saved keys.", id = 43)
}

class ExpiryWorker(private val context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = AppPrefs(context)
        if (!prefs.notificationEnabled) return Result.success()
        val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        val index: Map<String, String> = runCatching {
            PKJson.decodeFromString(mapSerializer, prefs.alertIndex)
        }.getOrDefault(emptyMap())
        if (index.isEmpty()) return Result.success()
        val today = LocalDate.now()
        val fired: MutableMap<String, String> = runCatching {
            PKJson.decodeFromString(mapSerializer, prefs.alertFired)
        }.getOrDefault(emptyMap()).toMutableMap()
        var due = false
        for ((hash, value) in index) {
            val expiry = runCatching { LocalDate.parse(value.substringBefore('|')) }.getOrNull() ?: continue
            val offsets = value.substringAfter('|', "30,7,3,1,0").split(',').mapNotNull { it.trim().toIntOrNull() }
            val days = java.time.temporal.ChronoUnit.DAYS.between(today, expiry).toInt()
            if (days < 0) continue
            if (days in offsets) {
                val dedupeKey = "$hash|$days|${today.toEpochDay()}"
                if (fired[dedupeKey] == null) {
                    due = true
                    fired[dedupeKey] = today.toString()
                }
            }
        }
        if (due) {
            postAlertNotification(context, "A saved key needs review in your vault.", id = 42)
            // Prune entries older than 14 days.
            val cutoff = today.minusDays(14).toString()
            val pruned = fired.filterValues { value -> value >= cutoff }
            prefs.alertFired = PKJson.encodeToString(mapSerializer, pruned)
        }
        return Result.success()
    }
}

class ReminderMaintenanceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Reboot and time-zone changes: WorkManager persists work, but rescheduling recalculates the
        // local-date based reminder windows and keeps the anonymous index in sync without opening the vault.
        runCatching { scheduleAlerts(context, force = false) }
    }
}
