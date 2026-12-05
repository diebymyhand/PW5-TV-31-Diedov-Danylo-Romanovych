package com.example.thermalpowerstation

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.thermalpowerstation.pw17.MonitoringScreen
import com.example.thermalpowerstation.pw18.DispatcherScreen
import com.example.thermalpowerstation.pw18.StationEvent
import com.example.thermalpowerstation.pw18.StationNotifications
import com.example.thermalpowerstation.pw19.ProductionScreen
import com.example.thermalpowerstation.pw20.TurbineScreen
import com.example.thermalpowerstation.ui.theme.ThermalPowerStationTheme

class MainActivity : ComponentActivity() {
    private var detailRequest by mutableStateOf<StationEvent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        StationNotifications.initialize(this)
        if (savedInstanceState == null) readDetails(intent)
        setContent {
            ThermalPowerStationTheme {
                StationDashboard(this, detailRequest) { detailRequest = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readDetails(intent)
    }

    private fun readDetails(intent: Intent) {
        if (intent.action == StationNotifications.DETAILS) {
            detailRequest = StationEvent.fromId(intent.getIntExtra(StationNotifications.EVENT, -1))
        }
    }
}

private enum class Lesson(val label: String) {
    Sensors("17 · Сенсори"), Events("18 · Події"), Charts("19 · Графіки"), Turbine("20 · Турбіна")
}

@Composable
private fun StationDashboard(activity: MainActivity, detailRequest: StationEvent?, onRequestHandled: () -> Unit) {
    var lesson by rememberSaveable { mutableStateOf(Lesson.Sensors) }
    var details by rememberSaveable { mutableStateOf<StationEvent?>(null) }
    val screenStates = rememberSaveableStateHolder()
    LaunchedEffect(detailRequest) {
        if (detailRequest != null) {
            lesson = Lesson.Events
            details = detailRequest
            onRequestHandled()
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().fillMaxHeight()) {
                Text(
                    "ТЕС на природному газі",
                    modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.headlineMedium
                )
                ChipRow {
                    Lesson.entries.forEach { item ->
                        FilterChip(
                            selected = lesson == item,
                            onClick = { lesson = item },
                            label = { Text(item.label) }
                        )
                    }
                }
                screenStates.SaveableStateProvider(lesson.name) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (lesson) {
                            Lesson.Sensors -> MonitoringScreen()
                            Lesson.Events -> DispatcherScreen(activity, details, { details = it })
                            Lesson.Charts -> ProductionScreen()
                            Lesson.Turbine -> TurbineScreen()
                        }
                    }
                }
            }
        }
    }
}
