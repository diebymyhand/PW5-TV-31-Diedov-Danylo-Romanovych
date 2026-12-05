package com.example.thermalpowerstation.pw18

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.thermalpowerstation.*
import com.example.thermalpowerstation.pw17.*
import java.text.DateFormat
import java.util.Date

private val dispatcherSensors = setOf(PlantSensor.Temperature, PlantSensor.Pressure, PlantSensor.Vibration)

@Composable
internal fun DispatcherScreen(
    activity: ComponentActivity,
    details: StationEvent?,
    onDetails: (StationEvent?) -> Unit
) {
    val context = activity.applicationContext
    val readings = rememberPlantSensors(dispatcherSensors)
    val records by StationNotifications.records.collectAsState()
    var selection by rememberSaveable { mutableStateOf(StationEvent.Turbine) }
    var minutes by rememberSaveable { mutableStateOf("5") }
    var showRationale by rememberSaveable { mutableStateOf(false) }
    var permissionRefresh by remember { mutableIntStateOf(0) }
    val permissionPrefs = remember(context) { context.getSharedPreferences("notification_permission", 0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionRefresh++
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionRefresh++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Перевіряємо системний дозвіл після повернення з діалогу або налаштувань.
    val notificationsEnabled = remember(permissionRefresh) { StationNotifications.enabled(context) }
    fun requestPermission() {
        permissionPrefs.edit().putBoolean("requested", true).apply()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    StationCard("Поточні показники") {
        dispatcherSensors.forEach { sensor ->
            Text(sensor.title, style = MaterialTheme.typography.labelLarge)
            Text(readingLabel(sensor, readings), style = MaterialTheme.typography.headlineSmall)
            readings[sensor]?.let {
                Text(if (it.simulated) "Симуляція" else "Сенсор пристрою", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    StationCard("Навчальні події диспетчера") {
        if (!notificationsEnabled) {
            Text("Увімкніть системні сповіщення, щоб отримувати події ТЕС.")
            Button(
                onClick = {
                    when {
                        Build.VERSION.SDK_INT >= 33 && !StationNotifications.hasPermission(context) &&
                            activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) ->
                            showRationale = true
                        Build.VERSION.SDK_INT >= 33 && !StationNotifications.hasPermission(context) &&
                            !permissionPrefs.getBoolean("requested", false) -> requestPermission()
                        else -> activity.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Увімкнути сповіщення") }
        }
        Button(
            onClick = {
                StationEvent.entries.forEach { event ->
                    StationNotifications.send(context, event, eventMessage(event, readings))
                }
            },
            enabled = notificationsEnabled,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Надіслати три події") }
    }

    StationCard("Відкладене нагадування") {
        ChipRow {
            StationEvent.entries.forEach { item ->
                val title = when (item) {
                    StationEvent.Boiler -> "Котел"
                    StationEvent.Gas -> "Газ"
                    StationEvent.Turbine -> "Турбіна"
                }
                FilterChip(selection == item, { selection = item }, { Text(title) })
            }
        }
        val duration = minutes.trim().toIntOrNull()?.takeIf { it in 1..1440 }
        NumericField(minutes, { minutes = it }, "Затримка, хв", duration == null, "Ціле число від 1 до 1440")
        Button(
            onClick = { duration?.let { StationNotifications.schedule(context, selection, eventMessage(selection, readings), it) } },
            enabled = duration != null && notificationsEnabled,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Запланувати нагадування") }
    }

    StationEvent.entries.forEach { event ->
        val record = records[event]
        StationCard(event.title) {
            Text(record?.status?.label ?: "Подію ще не створено", style = MaterialTheme.typography.titleMedium)
            if (record != null) {
                Text(record.message, style = MaterialTheme.typography.bodyMedium)
                if (record.status == EventStatus.Snoozed) {
                    Text("Орієнтовно ${DateFormat.getDateTimeInstance().format(Date(record.reminderAt))}")
                }
                if (record.status == EventStatus.Active) {
                    Button(
                        onClick = { StationNotifications.handle(context, event, record.token, StationNotifications.CONFIRM) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Підтвердити") }
                    OutlinedButton(
                        onClick = { StationNotifications.handle(context, event, record.token, StationNotifications.SNOOZE) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Відкласти на 5 хв") }
                }
            }
            TextButton(onClick = { onDetails(event) }) { Text("Деталі") }
        }
    }

    if (showRationale) {
        AlertDialog(
            onDismissRequest = { showRationale = false },
            title = { Text("Сповіщення ТЕС") },
            text = { Text("Дозвіл потрібен, щоб бачити події диспетчера та відкладені нагадування поза застосунком.") },
            confirmButton = {
                TextButton(onClick = { showRationale = false; requestPermission() }) { Text("Продовжити") }
            },
            dismissButton = { TextButton(onClick = { showRationale = false }) { Text("Скасувати") } }
        )
    }
    details?.let { event ->
        val record = records[event]
        AlertDialog(
            onDismissRequest = { onDetails(null) },
            title = { Text(event.title) },
            text = {
                Column {
                    Text(record?.status?.label ?: "Подію ще не створено", style = MaterialTheme.typography.titleMedium)
                    record?.let { Text(it.message) }
                    val sensor = when (event) {
                        StationEvent.Boiler -> PlantSensor.Temperature
                        StationEvent.Gas -> PlantSensor.Pressure
                        StationEvent.Turbine -> PlantSensor.Vibration
                    }
                    Text("Поточний показник · ${readingLabel(sensor, readings)}")
                }
            },
            confirmButton = { TextButton(onClick = { onDetails(null) }) { Text("Закрити") } }
        )
    }
}

private fun readingLabel(sensor: PlantSensor, readings: Map<PlantSensor, SensorReading>): String =
    readings[sensor]?.let { "${it.value(sensor).metric()} ${sensor.unit}" } ?: "Очікування даних"

private fun eventMessage(event: StationEvent, readings: Map<PlantSensor, SensorReading>): String {
    val sensor = when (event) {
        StationEvent.Boiler -> PlantSensor.Temperature
        StationEvent.Gas -> PlantSensor.Pressure
        StationEvent.Turbine -> PlantSensor.Vibration
    }
    val source = when (readings[sensor]?.simulated) {
        true -> " · симуляція"
        false -> " · сенсор пристрою"
        null -> ""
    }
    return "Навчальна подія. ${sensor.title} · ${readingLabel(sensor, readings)}$source"
}
