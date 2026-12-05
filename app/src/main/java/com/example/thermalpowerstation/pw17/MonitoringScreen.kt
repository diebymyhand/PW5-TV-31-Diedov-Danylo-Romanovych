package com.example.thermalpowerstation.pw17

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.thermalpowerstation.*
import kotlinx.coroutines.delay

private val monitors = PlantSensor.entries.filter { it != PlantSensor.Rotation }

@Composable
internal fun MonitoringScreen() {
    var active by rememberSaveable { mutableIntStateOf((1 shl monitors.size) - 1) }
    var filter by rememberSaveable { mutableStateOf<PlantSensor?>(null) }
    var overOnly by rememberSaveable { mutableStateOf(false) }
    var sortByValue by rememberSaveable { mutableStateOf(false) }
    var thresholds by rememberSaveable { mutableStateOf(FloatArray(monitors.size) { monitors[it].threshold }) }
    val sensors = remember(active) { monitors.filter { active and (1 shl it.ordinal) != 0 }.toSet() }
    val readings = rememberPlantSensors(sensors)
    val latest by rememberUpdatedState(readings)
    val history = remember { mutableStateMapOf<PlantSensor, List<Float>>() }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(sensors, lifecycle) {
        history.keys.toList().filter { it !in sensors }.forEach { history.remove(it) }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                latest.forEach { (sensor, reading) ->
                    history[sensor] = (history[sensor].orEmpty() + reading.value(sensor)).takeLast(32)
                }
                delay(500)
            }
        }
    }

    StationCard("Сенсори ТЕС") {
        Text(
            "Апаратні показники описують середовище пристрою. За відсутності сенсора використовується симуляція.",
            style = MaterialTheme.typography.bodyMedium
        )
        ChipRow {
            monitors.forEach { sensor ->
                FilterChip(
                    selected = sensor in sensors,
                    onClick = {
                        active = active xor (1 shl sensor.ordinal)
                        if (filter == sensor && active and (1 shl sensor.ordinal) == 0) filter = null
                    },
                    label = { Text(sensor.title) }
                )
            }
        }
    }
    StationCard("Фільтри й сортування") {
        ChipRow {
            FilterChip(filter == null, { filter = null }, { Text("Усі типи") })
            sensors.forEach { sensor ->
                FilterChip(filter == sensor, { filter = sensor }, { Text(sensor.title) })
            }
        }
        ChipRow {
            FilterChip(overOnly, { overOnly = !overOnly }, { Text("Лише перевищення") })
            FilterChip(!sortByValue, { sortByValue = false }, { Text("За назвою") })
            FilterChip(sortByValue, { sortByValue = true }, { Text("За значенням ↓") })
        }
    }

    val visible = sensors.filter { sensor ->
        (filter == null || filter == sensor) &&
            (!overOnly || readings[sensor]?.value(sensor)?.let { it > thresholds[sensor.ordinal] } == true)
    }.let { items ->
        if (sortByValue) items.sortedByDescending { readings[it]?.value(it) ?: Float.NEGATIVE_INFINITY }
        else items.sortedWith(compareBy(java.text.Collator.getInstance(java.util.Locale.forLanguageTag("uk"))) { it.title })
    }
    if (visible.isEmpty()) {
        Text(if (sensors.isEmpty()) "Увімкніть сенсор для моніторингу." else "За цими фільтрами показників немає.")
    }
    visible.forEach { sensor ->
        key(sensor) {
            val reading = readings[sensor]
            val threshold = thresholds[sensor.ordinal]
            val over = reading?.value(sensor)?.let { it > threshold } == true
            StationCard(sensor.title) {
                Text(
                    reading?.let { "${it.value(sensor).metric()} ${sensor.unit}" } ?: "Очікування даних",
                    style = MaterialTheme.typography.headlineLarge,
                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    when (reading?.simulated) {
                        true -> "Симуляція"
                        false -> "Сенсор пристрою"
                        null -> "Перший вимір ще не отримано"
                    } + if (over) " · Поріг перевищено" else "",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text("Історія · до 32 вимірів", style = MaterialTheme.typography.labelMedium)
                SensorHistory(history[sensor].orEmpty(), threshold, over)
                ThresholdEditor(sensor, threshold) { updated ->
                    thresholds = thresholds.copyOf().also { it[sensor.ordinal] = updated }
                }
            }
        }
    }
}

@Composable
private fun ThresholdEditor(sensor: PlantSensor, threshold: Float, onThreshold: (Float) -> Unit) {
    var draft by rememberSaveable(sensor) { mutableStateOf(threshold.metric()) }
    val valid = draft.decimal()?.takeIf { it in sensor.limits }
    NumericField(
        draft, { draft = it }, "Аварійний поріг, ${sensor.unit}", valid == null,
        "Діапазон ${sensor.limits.start.metric(0)} – ${sensor.limits.endInclusive.metric(0)}"
    )
    Slider(
        value = valid ?: threshold,
        onValueChange = { draft = it.metric() },
        valueRange = sensor.limits
    )
    Button(onClick = { valid?.let(onThreshold) }, enabled = valid != null, modifier = Modifier.fillMaxWidth()) {
        Text("Застосувати поріг")
    }
    Text("Чинний поріг ${threshold.metric()} ${sensor.unit}", style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun SensorHistory(values: List<Float>, threshold: Float, over: Boolean) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(60.dp)) {
        if (values.isEmpty()) return@Canvas
        val bottom = minOf(values.min(), threshold)
        val top = maxOf(values.max(), threshold)
        fun y(value: Float) = size.height * (0.9f - 0.8f * (value - bottom) / (top - bottom).coerceAtLeast(0.01f))
        drawLine(colors.error.copy(alpha = 0.45f), Offset(0f, y(threshold)), Offset(size.width, y(threshold)), 1.dp.toPx())
        val color = if (over) colors.error else colors.primary
        val step = size.width / 31
        val path = Path()
        // Нові виміри з'являються праворуч, поріг має ту саму шкалу.
        values.forEachIndexed { index, value ->
            val x = size.width - (values.lastIndex - index) * step
            if (index == 0) path.moveTo(x, y(value)) else path.lineTo(x, y(value))
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
        drawCircle(color, 2.dp.toPx(), Offset(size.width - 2.dp.toPx(), y(values.last())))
    }
}
