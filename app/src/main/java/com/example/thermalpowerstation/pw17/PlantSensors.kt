package com.example.thermalpowerstation.pw17

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.math.sqrt

internal data class Vector3(val x: Float, val y: Float = 0f, val z: Float = 0f) {
    val magnitude get() = sqrt(x * x + y * y + z * z)
    operator fun minus(other: Vector3) = Vector3(x - other.x, y - other.y, z - other.z)
    operator fun plus(other: Vector3) = Vector3(x + other.x, y + other.y, z + other.z)
    operator fun times(factor: Float) = Vector3(x * factor, y * factor, z * factor)
}

internal enum class PlantSensor(
    val title: String,
    val unit: String,
    val type: Int,
    val threshold: Float,
    val limits: ClosedFloatingPointRange<Float>,
    private val baseline: Float,
    private val amplitude: Float
) {
    Vibration("Вібрація", "м/с²", Sensor.TYPE_ACCELEROMETER, 2f, 0f..20f, 0.9f, 0.75f),
    Temperature("Температура", "°C", Sensor.TYPE_AMBIENT_TEMPERATURE, 520f, -40f..800f, 505f, 35f),
    Pressure("Тиск", "кПа", Sensor.TYPE_PRESSURE, 240f, 0f..600f, 225f, 30f),
    Light("Освітленість", "лк", Sensor.TYPE_LIGHT, 600f, 0f..10000f, 480f, 160f),
    Rotation("Кутова швидкість", "рад/с", Sensor.TYPE_GYROSCOPE, 3f, 0f..20f, 1.3f, 0.9f);

    fun simulate(time: Float): Vector3 = when (this) {
        Vibration, Rotation -> Vector3(
            amplitude * sin(time), baseline * sin(time * 0.71f), amplitude * sin(time * 0.43f)
        )
        else -> Vector3(baseline + amplitude * sin(time * 0.6f + ordinal))
    }
}

internal data class SensorReading(val vector: Vector3, val simulated: Boolean) {
    fun value(sensor: PlantSensor): Float = when (sensor) {
        PlantSensor.Vibration, PlantSensor.Rotation -> vector.magnitude
        else -> vector.x
    }
}

@Composable
internal fun rememberPlantSensors(sensors: Set<PlantSensor>, intervalMs: Long = 250L): Map<PlantSensor, SensorReading> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val manager = remember(context) { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val devices = remember(manager, sensors) { sensors.associateWith { manager.getDefaultSensor(it.type) } }
    val latest = remember(manager, sensors) { mutableMapOf<PlantSensor, Vector3>() }
    val registered = remember(manager, sensors) { mutableSetOf<PlantSensor>() }
    var running by remember(lifecycle) { mutableStateOf(false) }
    var readings by remember(sensors) { mutableStateOf(emptyMap<PlantSensor, SensorReading>()) }

    DisposableEffect(manager, lifecycle, sensors) {
        var gravity: Vector3? = null
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val sensor = devices.keys.firstOrNull { it.type == event.sensor.type } ?: return
                val raw = Vector3(event.values[0], event.values.getOrElse(1) { 0f }, event.values.getOrElse(2) { 0f })
                // Емулятор може оголосити сенсор доступним і повернути службове значення.
                val valid = when (sensor) {
                    PlantSensor.Temperature -> raw.x in -273.15f..1500f
                    PlantSensor.Pressure -> raw.x in 1f..10000f
                    PlantSensor.Light -> raw.x.isFinite() && raw.x >= 0f
                    else -> raw.magnitude.isFinite()
                }
                if (!valid) {
                    latest.remove(sensor)
                    return
                }
                latest[sensor] = when (sensor) {
                    PlantSensor.Vibration -> {
                        // Віднімаємо повільну складову гравітації, залишаючи коливання.
                        val filtered = (gravity ?: raw) * 0.9f + raw * 0.1f
                        gravity = filtered
                        raw - filtered
                    }
                    PlantSensor.Pressure -> Vector3(raw.x / 10f) // гПа → кПа
                    else -> raw
                }
            }
        }
        // Реєструємо слухача лише у видимому екрані й звільняємо його при виході.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    devices.forEach { (kind, device) ->
                        if (device != null && manager.registerListener(listener, device, SensorManager.SENSOR_DELAY_GAME)) {
                            registered.add(kind)
                        }
                    }
                    running = true
                }
                Lifecycle.Event.ON_STOP -> {
                    running = false
                    manager.unregisterListener(listener)
                    registered.clear()
                    latest.clear()
                    gravity = null
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            manager.unregisterListener(listener)
            registered.clear()
            latest.clear()
        }
    }

    LaunchedEffect(running, sensors, intervalMs) {
        if (!running) return@LaunchedEffect
        var time = 0f
        while (true) {
            readings = sensors.mapNotNull { sensor ->
                val value = latest[sensor]
                when {
                    value != null -> sensor to SensorReading(value, false)
                    sensor !in registered || time >= 1f -> sensor to SensorReading(sensor.simulate(time), true)
                    else -> null
                }
            }.toMap()
            delay(intervalMs)
            time += intervalMs / 1000f
        }
    }
    return readings
}
