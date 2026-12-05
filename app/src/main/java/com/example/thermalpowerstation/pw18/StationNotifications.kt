package com.example.thermalpowerstation.pw18

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.thermalpowerstation.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class StationEvent(val id: Int, val channel: String, val title: String, val importance: Int) {
    Boiler(501, "boiler_temperature", "Критична температура котла", NotificationManager.IMPORTANCE_HIGH),
    Gas(502, "gas_pressure", "Тиск природного газу", NotificationManager.IMPORTANCE_HIGH),
    Turbine(503, "turbine_inspection", "Планова перевірка турбіни", NotificationManager.IMPORTANCE_DEFAULT);

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id }
    }
}

internal enum class EventStatus(val label: String) {
    Active("Активне"), Confirmed("Підтверджене"), Snoozed("Відкладене"),
    Dismissed("Закрите"), Blocked("Доставку заблоковано")
}

internal data class EventRecord(
    val token: String,
    val message: String,
    val status: EventStatus,
    val reminderAt: Long = 0L
)

internal object StationNotifications {
    const val DETAILS = "com.example.thermalpowerstation.DETAILS"
    const val EVENT = "event"
    const val TOKEN = "token"
    const val CONFIRM = "confirm"
    const val SNOOZE = "snooze"
    const val DISMISS = "dismiss"

    private val updates = MutableStateFlow<Map<StationEvent, EventRecord>>(emptyMap())
    val records = updates.asStateFlow()
    private var initialized = false

    private fun preferences(context: Context) = context.getSharedPreferences("station_events", Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    // UI, приймач і воркер змінюють стан послідовно на головному потоці.
    fun initialize(context: Context) {
        if (initialized) return
        val preferences = preferences(context)
        updates.value = StationEvent.entries.mapNotNull { event ->
            val saved = preferences.getString(event.channel, null) ?: return@mapNotNull null
            runCatching {
                val json = JSONObject(saved)
                event to EventRecord(
                    json.getString(TOKEN), json.getString("message"),
                    EventStatus.valueOf(json.getString("status")), json.optLong("reminderAt")
                )
            }.getOrNull()
        }.toMap()
        if (Build.VERSION.SDK_INT >= 26) {
            manager(context).createNotificationChannels(StationEvent.entries.map {
                NotificationChannel(it.channel, it.title, it.importance)
            })
        }
        initialized = true
    }

    fun hasPermission(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun enabled(context: Context): Boolean =
        hasPermission(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun save(context: Context, event: StationEvent, record: EventRecord) {
        val json = JSONObject()
            .put(TOKEN, record.token).put("message", record.message)
            .put("status", record.status.name).put("reminderAt", record.reminderAt)
        preferences(context).edit().putString(event.channel, json.toString()).apply()
        updates.value = updates.value + (event to record)
    }

    fun send(context: Context, event: StationEvent, message: String) {
        initialize(context)
        WorkManager.getInstance(context).cancelUniqueWork(event.channel)
        publish(context, event, EventRecord(UUID.randomUUID().toString(), message, EventStatus.Active))
    }

    fun schedule(context: Context, event: StationEvent, message: String, minutes: Int) {
        initialize(context)
        val record = EventRecord(
            UUID.randomUUID().toString(), message, EventStatus.Snoozed,
            System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(minutes.toLong())
        )
        val work = OneTimeWorkRequestBuilder<StationReminderWorker>()
            .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
            .setInputData(workDataOf(EVENT to event.id, TOKEN to record.token))
            .build()
        save(context, event, record)
        WorkManager.getInstance(context).enqueueUniqueWork(event.channel, ExistingWorkPolicy.REPLACE, work)
        manager(context).cancel(event.id)
    }

    fun handle(context: Context, event: StationEvent, token: String, action: String) {
        initialize(context)
        val record = updates.value[event]?.takeIf { it.token == token && it.status == EventStatus.Active } ?: return
        when (action) {
            CONFIRM -> {
                save(context, event, record.copy(status = EventStatus.Confirmed))
                manager(context).cancel(event.id)
            }
            SNOOZE -> schedule(context, event, record.message, 5)
            DISMISS -> save(context, event, record.copy(status = EventStatus.Dismissed))
        }
    }

    fun remind(context: Context, event: StationEvent, token: String) {
        initialize(context)
        val record = updates.value[event]?.takeIf { it.token == token && it.status == EventStatus.Snoozed } ?: return
        publish(context, event, record.copy(token = UUID.randomUUID().toString(), status = EventStatus.Active, reminderAt = 0))
    }

    private fun publish(context: Context, event: StationEvent, record: EventRecord) {
        val notifications = manager(context)
        val allowed = enabled(context) && (Build.VERSION.SDK_INT < 26 ||
            notifications.getNotificationChannel(event.channel)?.importance != NotificationManager.IMPORTANCE_NONE)
        if (!allowed) {
            notifications.cancel(event.id)
            save(context, event, record.copy(status = EventStatus.Blocked))
            return
        }

        // Деталі відкриває Activity напряму, решта дій адресована приватному приймачу.
        fun action(name: String): PendingIntent = PendingIntent.getBroadcast(
            context, event.id,
            Intent(context, StationActionReceiver::class.java).setAction(name)
                .setData(Uri.parse("station://event/${event.id}/${record.token}"))
                .putExtra(EVENT, event.id).putExtra(TOKEN, record.token),
            PendingIntent.FLAG_IMMUTABLE
        )
        val details = PendingIntent.getActivity(
            context, event.id,
            Intent(context, MainActivity::class.java).setAction(DETAILS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EVENT, event.id),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, event.channel)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(event.title)
            .setContentText(record.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(record.message))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(if (event == StationEvent.Turbine) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(details)
            .setDeleteIntent(action(DISMISS))
            .addAction(0, "Підтвердити", action(CONFIRM))
            .addAction(0, "Відкласти", action(SNOOZE))
            .addAction(0, "Деталі", details)
            .build()
        val status = try {
            notifications.notify(event.id, notification)
            EventStatus.Active
        } catch (_: SecurityException) {
            EventStatus.Blocked
        }
        save(context, event, record.copy(status = status))
    }
}

class StationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = StationEvent.fromId(intent.getIntExtra(StationNotifications.EVENT, -1)) ?: return
        val token = intent.getStringExtra(StationNotifications.TOKEN) ?: return
        StationNotifications.handle(context, event, token, intent.action ?: return)
    }
}

class StationReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main) {
        val event = StationEvent.fromId(inputData.getInt(StationNotifications.EVENT, -1))
            ?: return@withContext Result.failure()
        val token = inputData.getString(StationNotifications.TOKEN) ?: return@withContext Result.failure()
        StationNotifications.remind(applicationContext, event, token)
        Result.success()
    }
}
