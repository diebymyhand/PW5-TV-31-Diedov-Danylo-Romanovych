package com.example.thermalpowerstation.pw19

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.thermalpowerstation.*
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class Interval(val label: String, val hours: Int, val count: Int) {
    Hour("Години", 1, 24), Day("Дні", 24, 14), Week("Тижні", 168, 8);

    fun bucket(index: Int): String = when (this) {
        Hour -> "%02d:00".format(index)
        Day -> "День ${index + 1}"
        Week -> "Тиждень ${index + 1}"
    }
}

private data class HourlySample(val actual: Float, val forecast: Float, val gas: Float)
private data class Bucket(
    val label: String,
    val actual: Float,
    val forecast: Float,
    val gas: Float,
    val peak: Float,
    val peakGas: Float
)

private val simulation = List(8 * 7 * 24) { hour ->
    val forecast = 205f + 36f * sin((hour % 24 - 7) * 0.26f) + 23f * sin(hour * 0.073f)
    val actual = forecast + 17f * sin(hour * 1.49f) + 9f * sin(hour * 0.23f)
    HourlySample(actual, forecast, actual * (0.216f + 0.012f * sin(hour * 0.17f)))
}

// Потужність усереднюємо за період, а обсяг газу підсумовуємо.
private fun buckets(interval: Interval): List<Bucket> =
    simulation.takeLast(interval.count * interval.hours).chunked(interval.hours).mapIndexed { index, hours ->
        Bucket(
            interval.bucket(index),
            hours.map { it.actual }.average().toFloat(),
            hours.map { it.forecast }.average().toFloat(),
            hours.sumOf { it.gas.toDouble() }.toFloat(),
            hours.maxOf { it.actual },
            hours.maxOf { it.gas }
        )
    }

@Composable
internal fun ProductionScreen() {
    var interval by rememberSaveable { mutableStateOf(Interval.Hour) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var draft by rememberSaveable { mutableStateOf("1,0") }
    var window by rememberSaveable { mutableFloatStateOf(1f) }
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    val data = remember(interval) { buckets(interval) }
    val count = ceil(data.size / zoom).toInt().coerceIn(2, data.size)
    val first = ((data.size - count) * window).roundToInt()
    val visible = data.subList(first, first + count)
    val range = 1f..4f
    val pendingZoom = draft.decimal()?.takeIf { it in range }

    StationCard("Виробіток і витрата газу") {
        Text("Симуляція роботи ТЕС", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        ChipRow {
            Interval.entries.forEach { item ->
                FilterChip(interval == item, { interval = item; selected = -1 }, { Text(item.label) })
            }
        }
        Text("Факт · МВт", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        Text("Прогноз · МВт", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelLarge)
        Text("Витрата газу · тис. м³", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
        CombinedChart(visible, selected - first) { selected = first + it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(visible.first().label, style = MaterialTheme.typography.labelSmall)
            Text(visible.last().label, style = MaterialTheme.typography.labelSmall)
        }
        Text("Торкніться графіка, щоб вибрати період.", style = MaterialTheme.typography.bodySmall)
    }

    data.getOrNull(selected)?.takeIf { selected in first until first + count }?.let { point ->
        StationCard(point.label) {
            Text("${point.actual.metric()} МВт", style = MaterialTheme.typography.headlineMedium)
            Text("Прогноз ${point.forecast.metric()} МВт · Газ ${point.gas.metric()} тис. м³")
        }
    }

    StationCard("Підсумок за інтервал") {
        Text("Середнє навантаження", style = MaterialTheme.typography.labelLarge)
        Text("${data.map { it.actual }.average().toFloat().metric()} МВт", style = MaterialTheme.typography.headlineLarge)
        Text("Пікове годинне навантаження", style = MaterialTheme.typography.labelLarge)
        Text("${data.maxOf { it.peak }.metric()} МВт", style = MaterialTheme.typography.headlineLarge)
        Text("Загальний обсяг газу", style = MaterialTheme.typography.labelLarge)
        Text("${data.sumOf { it.gas.toDouble() }.toFloat().metric()} тис. м³", style = MaterialTheme.typography.headlineMedium)
        Text("Піковий обсяг газу за годину", style = MaterialTheme.typography.labelLarge)
        Text("${data.maxOf { it.peakGas }.metric()} тис. м³", style = MaterialTheme.typography.headlineMedium)
    }

    StationCard("Масштаб графіка") {
        NumericField(draft, { draft = it }, "Масштаб ×", pendingZoom == null, "Від 1 до 4")
        Button(
            onClick = { pendingZoom?.let { zoom = it; selected = -1 } },
            enabled = pendingZoom != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Застосувати масштаб") }
        Text("Чинний масштаб ×${zoom.metric()}", style = MaterialTheme.typography.labelMedium)
        if (count < data.size) {
            Text("Позиція у часовому ряді", style = MaterialTheme.typography.labelLarge)
            Slider(window, { window = it })
        }
    }
}

@Composable
private fun CombinedChart(points: List<Bucket>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val latestSelect by rememberUpdatedState(onSelect)
    val maxMw = ceil(points.maxOf { maxOf(it.actual, it.forecast) } / 50) * 50
    val maxGas = ceil(points.maxOf { it.gas } / 10) * 10
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${maxMw.metric(0)} МВт", style = MaterialTheme.typography.labelSmall)
        Text("${maxGas.metric(0)} тис. м³", style = MaterialTheme.typography.labelSmall)
    }
    Canvas(
        Modifier.fillMaxWidth().height(208.dp).semantics {
            contentDescription = "Графік виробітку, витрати газу та прогнозу"
            stateDescription = points.getOrNull(selected)?.label ?: "Період не вибрано"
            customActions = buildList {
                if (selected in 1..points.lastIndex) {
                    add(CustomAccessibilityAction("Попередній період") { onSelect(selected - 1); true })
                }
                if (selected < points.lastIndex) {
                    add(CustomAccessibilityAction("Наступний період") { onSelect((selected + 1).coerceAtLeast(0)); true })
                }
            }
        }.pointerInput(points.size) {
            detectTapGestures { position ->
                latestSelect((position.x / size.width * points.size).toInt().coerceIn(points.indices))
            }
        }
    ) {
        val step = size.width / points.size
        val barWidth = step * 0.25f
        val top = 8.dp.toPx()
        val height = size.height - top
        fun y(fraction: Float) = top + height * (1 - fraction)
        repeat(5) { index ->
            val level = y(index / 4f)
            drawLine(colors.outlineVariant, Offset(0f, level), Offset(size.width, level), 1.dp.toPx())
        }
        if (selected in points.indices) {
            drawRect(colors.primary.copy(alpha = 0.13f), Offset(selected * step, top), Size(step, height))
        }
        val forecast = Path()
        // Обидва стовпчики належать одному періоду. Газ має окрему шкалу праворуч.
        points.forEachIndexed { index, point ->
            val x = (index + 0.5f) * step
            val actualY = y(point.actual / maxMw)
            val gasY = y(point.gas / maxGas)
            val forecastY = y(point.forecast / maxMw)
            drawRect(colors.primary, Offset(x - barWidth, actualY), Size(barWidth, size.height - actualY))
            drawRect(colors.secondary.copy(alpha = 0.72f), Offset(x, gasY), Size(barWidth, size.height - gasY))
            if (index == 0) forecast.moveTo(x, forecastY) else forecast.lineTo(x, forecastY)
        }
        drawPath(forecast, colors.tertiary, style = Stroke(2.dp.toPx()))
        if (selected in points.indices) {
            drawCircle(colors.tertiary, 4.dp.toPx(), Offset((selected + 0.5f) * step, y(points[selected].forecast / maxMw)))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("0 МВт", style = MaterialTheme.typography.labelSmall)
        Text("0 тис. м³", style = MaterialTheme.typography.labelSmall)
    }
}
