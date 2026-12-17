package app.hipuppy.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.hipuppy.MainActivity
import app.hipuppy.R
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.secure.KeystoreBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

private val Context.reminderDataStore: DataStore<Preferences> by preferencesDataStore(name = "hipuppy_reminders")

@Serializable
data class ScheduledReminder(
    val contextId: String,
    val actionId: String,
    val title: String,
    val time: String, // "HH:MM"
) {
    val alarmKey: String get() = "$actionId@$time"
    val requestCode: Int get() = alarmKey.hashCode()
}

interface ReminderCoordinator {
    suspend fun syncContextReminders(contextId: String, reminders: List<ScheduledReminder>)
    suspend fun clearContextReminders(contextId: String)
    suspend fun clearAll()
    suspend fun rescheduleAll()
}

object NoOpReminderCoordinator : ReminderCoordinator {
    override suspend fun syncContextReminders(contextId: String, reminders: List<ScheduledReminder>) = Unit
    override suspend fun clearContextReminders(contextId: String) = Unit
    override suspend fun clearAll() = Unit
    override suspend fun rescheduleAll() = Unit
}

class ReminderScheduler(
    private val context: Context,
) : ReminderCoordinator {

    companion object {
        const val CHANNEL_ID = "hipuppy_reminders"
        const val EXTRA_ACTION_ID = "extra_action_id"
        const val EXTRA_CONTEXT_ID = "extra_context_id"
        const val EXTRA_TIME = "extra_time"
        // Sealed with a Keystore key: titles are decrypted task names.
        private val KEY_REMINDERS = stringPreferencesKey("scheduled_reminders_sealed")
        private val box = KeystoreBox("hipuppy_reminders")

        /** Looks up a reminder's title; null if it's gone (e.g. signed out). */
        suspend fun titleFor(context: Context, contextId: String, actionId: String, time: String): String? =
            ReminderScheduler(context).loadAll()
                .firstOrNull { it.contextId == contextId && it.actionId == actionId && it.time == time }
                ?.title

        fun parseTime(hhmm: String): LocalTime? {
            val parts = hhmm.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return LocalTime.of(h, m)
        }

        fun nextTriggerMillis(hhmm: String, now: ZonedDateTime = ZonedDateTime.now()): Long? {
            val targetTime = parseTime(hhmm) ?: return null
            val todayTarget = ZonedDateTime.of(now.toLocalDate(), targetTime, now.zone)
            val next = if (todayTarget.isAfter(now)) {
                todayTarget
            } else {
                ZonedDateTime.of(now.toLocalDate().plusDays(1), targetTime, now.zone)
            }
            return next.toInstant().toEpochMilli()
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.reminder_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.reminder_channel_desc)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    internal suspend fun loadAll(): List<ScheduledReminder> {
        val sealed = context.reminderDataStore.data.first()[KEY_REMINDERS] ?: return emptyList()
        val raw = box.open(sealed) ?: return emptyList()
        return runCatching { HiPuppyJson.decodeFromString<List<ScheduledReminder>>(raw.decodeToString()) }
            .getOrDefault(emptyList())
    }

    private suspend fun saveAll(list: List<ScheduledReminder>) {
        context.reminderDataStore.edit { prefs ->
            prefs[KEY_REMINDERS] = box.seal(HiPuppyJson.encodeToString(list).encodeToByteArray())
        }
    }

    override suspend fun syncContextReminders(contextId: String, reminders: List<ScheduledReminder>) {
        ensureChannel(context)
        val current = loadAll()
        val oldForContext = current.filter { it.contextId == contextId }
        oldForContext.forEach { cancelAlarm(it) }

        val validNew = reminders.filter { parseTime(it.time) != null }
        val merged = current.filter { it.contextId != contextId } + validNew
        saveAll(merged)
        validNew.forEach { scheduleAlarm(it) }
    }

    override suspend fun clearContextReminders(contextId: String) {
        val current = loadAll()
        current.filter { it.contextId == contextId }.forEach { cancelAlarm(it) }
        saveAll(current.filter { it.contextId != contextId })
    }

    override suspend fun clearAll() {
        loadAll().forEach { cancelAlarm(it) }
        context.reminderDataStore.edit { it.clear() }
        box.destroy()
    }

    override suspend fun rescheduleAll() {
        ensureChannel(context)
        loadAll().forEach { scheduleAlarm(it) }
    }

    fun scheduleAlarm(reminder: ScheduledReminder) {
        val triggerAt = nextTriggerMillis(reminder.time) ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildPendingIntent(reminder)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }

    private fun cancelAlarm(reminder: ScheduledReminder) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(buildPendingIntent(reminder))
    }

    private fun buildPendingIntent(reminder: ScheduledReminder): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "app.hipuppy.ACTION_REMINDER_${reminder.alarmKey}"
            putExtra(EXTRA_ACTION_ID, reminder.actionId)
            putExtra(EXTRA_CONTEXT_ID, reminder.contextId)
            putExtra(EXTRA_TIME, reminder.time)
        }
        return PendingIntent.getBroadcast(
            context,
            reminder.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val actionId = intent.getStringExtra(ReminderScheduler.EXTRA_ACTION_ID) ?: return
        val contextId = intent.getStringExtra(ReminderScheduler.EXTRA_CONTEXT_ID) ?: return
        val time = intent.getStringExtra(ReminderScheduler.EXTRA_TIME) ?: return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler.titleFor(context, contextId, actionId, time)?.let { title ->
                    show(context, contextId, actionId, title, time)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun show(context: Context, contextId: String, actionId: String, title: String, time: String) {
        ReminderScheduler.ensureChannel(context)

        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

        if (canNotify) {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPi = PendingIntent.getActivity(
                context,
                actionId.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            // The lock screen only ever shows the generic version.
            val public = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.reminder_body_private))
                .build()
            val notif = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.reminder_body, title))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(contentPi)
                .build()
            NotificationManagerCompat.from(context).notify((actionId + time).hashCode(), notif)
        }

        // Reschedule for tomorrow
        val next = ScheduledReminder(contextId, actionId, title, time)
        ReminderScheduler(context).scheduleAlarm(next)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler(context).rescheduleAll()
            } finally {
                pending.finish()
            }
        }
    }
}
