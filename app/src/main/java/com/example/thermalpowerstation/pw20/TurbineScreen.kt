package com.example.thermalpowerstation.pw20

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.thermalpowerstation.*
import com.example.thermalpowerstation.pw17.*
import kotlin.math.sqrt

private val vectorSensors = setOf(PlantSensor.Vibration, PlantSensor.Rotation)
private val scaleRange = 0.5f..5f

@Composable
internal fun TurbineScreen() {
    var palette by rememberSaveable { mutableIntStateOf(0) }
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    var draft by rememberSaveable { mutableStateOf("1,0") }
    var frozen by remember { mutableStateOf<Map<PlantSensor, SensorReading>?>(null) }
    val live = rememberPlantSensors(vectorSensors, intervalMs = 100)
    val readings = frozen ?: live
    val colors = MaterialTheme.colorScheme
    val vectorColors = listOf(colors.primary, colors.secondary, colors.tertiary)
    val acceleration = readings[PlantSensor.Vibration]
    val rotation = readings[PlantSensor.Rotation]

    StationCard("Діагностика валу турбіни") {
        Text("Проєкція на площину XY пристрою. Натисніть на індикатор, щоб зафіксувати показники.", style = MaterialTheme.typography.bodyMedium)
        VectorIndicator(
            acceleration?.vector ?: Vector3(0f), rotation?.vector ?: Vector3(0f), scale,
            vectorColors[palette], vectorColors[(palette + 1) % vectorColors.size],
            frozen != null, { frozen = if (frozen == null) live else null }
        )
        VectorMetric(PlantSensor.Vibration, acceleration, vectorColors[palette])
        VectorMetric(PlantSensor.Rotation, rotation, vectorColors[(palette + 1) % vectorColors.size])
    }
    StationCard("Налаштування індикатора") {
        Text("Колір вектора вібрації", style = MaterialTheme.typography.labelLarge)
        ChipRow {
            listOf("Мідний", "Вторинний", "Третинний").forEachIndexed { index, label ->
                FilterChip(palette == index, { palette = index }, { Text(label) })
            }
        }
        val valid = draft.decimal()?.takeIf { it in scaleRange }
        NumericField(draft, { draft = it }, "Масштаб ×", valid == null, "Від 0,5 до 5")
        Slider(scale, { scale = it; draft = it.metric() }, valueRange = scaleRange)
        Button(onClick = { valid?.let { scale = it } }, enabled = valid != null, modifier = Modifier.fillMaxWidth()) {
            Text("Застосувати масштаб")
        }
        Text("Чинний масштаб ×${scale.metric()}", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun VectorMetric(sensor: PlantSensor, reading: SensorReading?, color: Color) {
    Text(sensor.title, color = color, style = MaterialTheme.typography.titleMedium)
    if (reading == null) {
        Text("Очікування даних")
        return
    }
    val vector = reading.vector
    Text("${vector.magnitude.metric(2)} ${sensor.unit}", style = MaterialTheme.typography.headlineMedium)
    Text(
        "X ${vector.x.metric(2)} · Y ${vector.y.metric(2)} · Z ${vector.z.metric(2)} ${sensor.unit} · " +
            if (reading.simulated) "Симуляція" else "Сенсор пристрою",
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun VectorIndicator(
    acceleration: Vector3,
    rotation: Vector3,
    scale: Float,
    accelerationColor: Color,
    rotationColor: Color,
    frozen: Boolean,
    onToggle: () -> Unit
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val axis = MaterialTheme.colorScheme.outline
    // Анімуємо компоненти окремо, щоб стрілки рухалися плавно між вимірами.
    val ax by animateFloatAsState(acceleration.x * scale / 4f, tween(100), label = "ax")
    val ay by animateFloatAsState(acceleration.y * scale / 4f, tween(100), label = "ay")
    val gx by animateFloatAsState(rotation.x * scale / 4f, tween(100), label = "gx")
    val gy by animateFloatAsState(rotation.y * scale / 4f, tween(100), label = "gy")
    Box(Modifier.fillMaxWidth().height(228.dp)) {
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = "Координатна сітка векторів XY" }
                .clickable(onClickLabel = if (frozen) "Відновити вимірювання" else "Зафіксувати показники", onClick = onToggle)
        ) {
            val radius = size.minDimension * 0.42f
            for (index in -3..3) {
                val delta = radius * index / 3
                val color = if (index == 0) axis else grid
                drawLine(color, center + Offset(delta, -radius), center + Offset(delta, radius), 1.dp.toPx())
                drawLine(color, center + Offset(-radius, delta), center + Offset(radius, delta), 1.dp.toPx())
            }
            drawCircle(axis, radius, style = Stroke(1.dp.toPx()))
            drawCircle(grid, radius / 2, style = Stroke(1.dp.toPx()))
            drawVector(Offset(ax, -ay), radius, accelerationColor)
            drawVector(Offset(gx, -gy), radius, rotationColor)
            drawCircle(axis, 3.dp.toPx(), center)
        }
        Text("+Y", Modifier.align(androidx.compose.ui.Alignment.TopCenter), style = MaterialTheme.typography.labelSmall)
        Text("+X", Modifier.align(androidx.compose.ui.Alignment.CenterEnd), style = MaterialTheme.typography.labelSmall)
        if (frozen) Text("Пауза", Modifier.align(androidx.compose.ui.Alignment.BottomCenter), style = MaterialTheme.typography.labelMedium)
    }
}

private fun DrawScope.drawVector(vector: Offset, radius: Float, color: Color) {
    val length = sqrt(vector.x * vector.x + vector.y * vector.y)
    if (length < 0.005f) return
    val direction = vector / length
    val arrowLength = radius * length.coerceAtMost(1f)
    val tip = center + direction * arrowLength
    val head = minOf(arrowLength / 2, 12.dp.toPx())
    val base = tip - direction * head
    val wing = Offset(-direction.y, direction.x) * (head * 0.5f)
    drawLine(color, center, tip, 3.dp.toPx())
    drawLine(color, tip, base + wing, 3.dp.toPx())
    drawLine(color, tip, base - wing, 3.dp.toPx())
}
