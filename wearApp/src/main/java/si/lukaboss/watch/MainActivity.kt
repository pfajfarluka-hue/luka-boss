package si.lukaboss.watch

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.ScalingLazyColumn
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.compose.material.Scaffold
import kotlinx.coroutines.flow.collectAsState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LukaBossWatchApp() }
    }
}

@Composable
private fun LukaBossWatchApp() {
    val context = LocalContext.current
    val state by RideTrackerService.uiState.collectAsState()
    var startAfterPermission by remember { mutableStateOf(false) }
    var showingHistory by remember { mutableStateOf(false) }
    var savedRides by remember { mutableStateOf(RideStorage.load(context)) }

    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (startAfterPermission && grants.values.all { it }) {
            RideTrackerService.start(context)
        }
        startAfterPermission = false
    }

    fun requestStart() {
        if (hasRidePermissions(context)) {
            RideTrackerService.start(context)
        } else {
            startAfterPermission = true
            permissionLauncher.launch(requiredRidePermissions())
        }
    }

    MaterialTheme {
        Scaffold(
            timeText = { TimeText() },
            vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) }
        ) {
            if (showingHistory) {
                HistoryScreen(
                    rides = savedRides,
                    onBack = { showingHistory = false }
                )
            } else {
                RideScreen(
                    state = state,
                    onStart = ::requestStart,
                    onPause = { RideTrackerService.pause(context) },
                    onResume = { RideTrackerService.resume(context) },
                    onEnd = { RideTrackerService.end(context) },
                    onOpenGpsSettings = {
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    },
                    onNewRide = {
                        RideTrackerService.resetAfterSave()
                        savedRides = RideStorage.load(context)
                    },
                    onHistory = {
                        savedRides = RideStorage.load(context)
                        showingHistory = true
                    }
                )
            }
        }
    }
}

@Composable
private fun RideScreen(
    state: RideUiState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    onOpenGpsSettings: () -> Unit,
    onNewRide: () -> Unit,
    onHistory: () -> Unit
) {
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Text(
                text = "LUKA BOSS",
                color = Color(0xFF45E285),
                fontWeight = FontWeight.Bold
            )
        }

        when (state.phase) {
            RidePhase.IDLE -> {
                item { IdleCopy() }
                item { PrimaryButton("ZAČNI", onStart) }
                item { SecondaryButton("TURE", onHistory) }
            }

            RidePhase.STARTING -> {
                item { StatusCopy("Zaganjam turo", state.gpsMessage) }
                item { MetricGrid(state) }
                item { SecondaryButton("KONČAJ", onEnd) }
            }

            RidePhase.RIDING, RidePhase.PAUSED, RidePhase.STOPPING -> {
                item {
                    StatusCopy(
                        if (state.phase == RidePhase.PAUSED) "PAVZA" else "KOLESARIM",
                        state.gpsMessage
                    )
                }
                item { MetricGrid(state) }
                if (state.phase == RidePhase.RIDING) {
                    item { SecondaryButton("PAVZA", onPause) }
                }
                if (state.phase == RidePhase.PAUSED) {
                    item { PrimaryButton("NADALJUJ", onResume) }
                }
                item { SecondaryButton("KONČAJ IN SHRANI", onEnd) }
            }

            RidePhase.SAVED -> {
                item { StatusCopy("TURA SHRANJENA", "Samo na tvoji uri") }
                item { MetricGrid(state) }
                item { PrimaryButton("NOVA TURA", onNewRide) }
                item { SecondaryButton("TURE", onHistory) }
            }

            RidePhase.ERROR -> {
                item { StatusCopy("NE GRE", state.errorMessage ?: "Neznana napaka") }
                if (state.needsGpsSettings) {
                    item { PrimaryButton("GPS NASTAVITVE", onOpenGpsSettings) }
                }
                item { PrimaryButton("POSKUSI ZNOVA", onStart) }
                item { SecondaryButton("TURE", onHistory) }
            }
        }
    }
}

@Composable
private fun IdleCopy() {
    Column(
        modifier = Modifier.padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Kolesarska tura", fontWeight = FontWeight.Bold)
        Text(
            "GPS • hitrost • razdalja • pulz",
            modifier = Modifier.padding(top = 5.dp),
            color = Color.LightGray,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun StatusCopy(title: String, subtitle: String) {
    Column(
        modifier = Modifier.padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            subtitle,
            modifier = Modifier.padding(top = 4.dp),
            color = if (subtitle.contains("pripravljen")) Color(0xFF45E285) else Color.LightGray,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun MetricGrid(state: RideUiState) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Metric("HITROST", "${RideFormatters.speed(state.speedMetersPerSecond)} km/h")
            Metric("RAZDALJA", "${RideFormatters.distance(state.distanceMeters)} km")
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Metric("ČAS", RideFormatters.duration(state.elapsedSeconds))
            Metric("PULZ", "${RideFormatters.heartRate(state.heartRateBpm)} bpm")
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color.Gray, fontWeight = FontWeight.Bold)
        Text(value, modifier = Modifier.padding(top = 2.dp), fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF168A45))
    ) {
        Text(label, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SecondaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Text(label, textAlign = TextAlign.Center)
    }
}

@Composable
private fun HistoryScreen(rides: List<SavedRide>, onBack: () -> Unit) {
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item { Text("MOJE TURE", color = Color(0xFF45E285), fontWeight = FontWeight.Bold) }
        if (rides.isEmpty()) {
            item { StatusCopy("ŠE NI TURE", "Ko končaš prvo, bo shranjena tu.") }
        } else {
            rides.forEach { ride ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(RideFormatters.rideDate(ride.startedAtEpochMillis), fontWeight = FontWeight.Bold)
                    Text(
                        "${RideFormatters.distance(ride.distanceMeters)} km • ${RideFormatters.duration(ride.durationSeconds)}",
                        color = Color.LightGray
                    )
                }
            }
        }
        item { SecondaryButton("NAZAJ", onBack) }
    }
}

private fun requiredRidePermissions(): Array<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACTIVITY_RECOGNITION)
    if (Build.VERSION.SDK_INT <= 35) {
        add(Manifest.permission.BODY_SENSORS)
    } else {
        add("android.permission.health.READ_HEART_RATE")
    }
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

private fun hasRidePermissions(context: Context): Boolean =
    requiredRidePermissions()
        .filterNot { it == Manifest.permission.POST_NOTIFICATIONS }
        .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
