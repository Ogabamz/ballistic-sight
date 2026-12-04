package com.ballisticsight

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ballisticsight.core.ballistics.EnvironmentSpec
import com.ballisticsight.core.ballistics.ProjectileSpec
import com.ballisticsight.core.ballistics.SolveResult
import com.ballisticsight.core.geo.GeoMath
import com.ballisticsight.ui.SightingUiState
import com.ballisticsight.ui.SightingViewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.Locale
import kotlin.math.*

class MainActivity : ComponentActivity() {
    private val viewModel: SightingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF38BDF8),
                    secondary = Color(0xFF22C55E),
                    background = Color(0xFF0B1120),
                    surface = Color(0xFF111827)
                )
            ) {
                BallisticSightApp(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.sensorController.start()
    }

    override fun onPause() {
        super.onPause()
        viewModel.sensorController.stop()
    }
}

@SuppressLint("MissingPermission")
@Composable
fun BallisticSightApp(viewModel: SightingViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            fetchLastLocation(context, viewModel)
        }
    }

    LaunchedEffect(Unit) {
        val hasFine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine) {
            fetchLastLocation(context, viewModel)
        } else {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    // Haptic feedback when both elevation and azimuth lock
    val fullLock = state.isElevationLocked && state.isAzimuthLocked
    LaunchedEffect(fullLock) {
        if (fullLock) {
            triggerHapticPulse(context)
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0F172A)) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Map, contentDescription = "Map") },
                    label = { Text("Map & Target") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Explore, contentDescription = "Sight HUD") },
                    label = { Text("Sight HUD") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Tune, contentDescription = "Setup") },
                    label = { Text("Setup & Cal") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B1120))
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> MapPlannerScreen(
                    state = state,
                    onTapTarget = { lat, lon -> viewModel.setTargetPoint(lat, lon) },
                    onRefreshGps = { fetchLastLocation(context, viewModel) },
                    onGoToSight = { selectedTab = 1 }
                )
                1 -> SightingHudScreen(
                    state = state,
                    onTare = { viewModel.tareSensors() }
                )
                2 -> SetupAndCalibrationScreen(
                    state = state,
                    onUpdateProjectile = { viewModel.updateProjectile(it) },
                    onUpdateEnvironment = { viewModel.updateEnvironment(it) },
                    onToggleHighArc = { viewModel.setHighArc(it) },
                    onTare = { viewModel.tareSensors() },
                    onResetCal = { viewModel.resetSensorCalibration() },
                    onRescanAssets = { viewModel.scanOfflineAssets() }
                )
            }
        }
    }
}

@SuppressLint("MissingPermission")
private fun fetchLastLocation(context: Context, viewModel: SightingViewModel) {
    try {
        val client = LocationServices.getFusedLocationProviderClient(context)
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    viewModel.updateLauncherLocation(
                        loc.latitude,
                        loc.longitude,
                        if (loc.hasAltitude()) loc.altitude else null,
                        if (loc.hasAccuracy()) loc.accuracy else null
                    )
                }
            }
    } catch (_: Exception) {
    }
}

private fun triggerHapticPulse(context: Context) {
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    } catch (_: Exception) {
    }
}

@Composable
fun MapPlannerScreen(
    state: SightingUiState,
    onTapTarget: (Double, Double) -> Unit,
    onRefreshGps: () -> Unit,
    onGoToSight: () -> Unit
) {
    var mapScaleMeters by remember { mutableFloatStateOf(250f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    "OFFLINE TACTICAL GRID",
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Text(
                    if (state.hasGpsFix)
                        "GPS LOCKED (±${state.gpsAccuracyM?.toInt() ?: 0}m) • SRTM Tiles: ${state.srtmTileCount}"
                    else
                        "SIMULATED ORIGIN (Tap GPS icon for fix) • SRTM Tiles: ${state.srtmTileCount}",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp
                )
            }
            IconButton(onClick = onRefreshGps) {
                Icon(Icons.Default.MyLocation, contentDescription = "GPS Fix", tint = Color(0xFF38BDF8))
            }
        }

        // Interactive Tactical Radar / Offline Grid Map Canvas (Tap anywhere to set target)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF0F172A), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
                .pointerInput(state.launcherPoint, mapScaleMeters) {
                    detectTapGestures { offset ->
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val radiusPx = min(cx, cy) * 0.9f
                        val dxPx = offset.x - cx
                        val dyPx = cy - offset.y // North is up

                        val distM = (hypot(dxPx, dyPx) / radiusPx) * mapScaleMeters
                        val bearingRad = atan2(dxPx.toDouble(), dyPx.toDouble())
                        val bearingDeg = ((Math.toDegrees(bearingRad) % 360.0) + 360.0) % 360.0

                        val dest = GeoMath.destinationPoint(state.launcherPoint, distM.toDouble(), bearingDeg)
                        onTapTarget(dest.latDeg, dest.lonDeg)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val maxR = min(cx, cy) * 0.9f

                // Range rings
                for (i in 1..4) {
                    val r = maxR * (i / 4f)
                    drawCircle(
                        color = Color(0xFF1E293B),
                        radius = r,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2f)
                    )
                }

                // Crosshairs
                drawLine(Color(0xFF1E293B), Offset(cx - maxR, cy), Offset(cx + maxR, cy), 2f)
                drawLine(Color(0xFF1E293B), Offset(cx, cy - maxR), Offset(cx, cy + maxR), 2f)

                // Target vector line
                val dist = state.targetVector.distanceM.toFloat()
                val brgRad = Math.toRadians(state.targetVector.bearingTrueDeg)
                val targetR = ((dist / mapScaleMeters) * maxR).coerceAtMost(maxR * 1.15f)
                val tx = cx + (targetR * sin(brgRad)).toFloat()
                val ty = cy - (targetR * cos(brgRad)).toFloat()

                drawLine(
                    color = Color(0xFF38BDF8),
                    start = Offset(cx, cy),
                    end = Offset(tx, ty),
                    strokeWidth = 4f
                )

                // Launcher origin dot
                drawCircle(color = Color(0xFF22C55E), radius = 10f, center = Offset(cx, cy))

                // Target pin
                drawCircle(color = Color(0xFFEF4444), radius = 12f, center = Offset(tx, ty))
                drawCircle(
                    color = Color.White,
                    radius = 18f,
                    center = Offset(tx, ty),
                    style = Stroke(width = 2f)
                )
            }

            // Zoom controls overlay
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(
                    onClick = { mapScaleMeters = (mapScaleMeters * 0.6f).coerceAtLeast(30f) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) { Text("+") }
                FilledTonalButton(
                    onClick = { mapScaleMeters = (mapScaleMeters * 1.5f).coerceAtMost(2000f) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) { Text("-") }
            }

            Text(
                text = "Tap map to place target • Outer Ring: ${mapScaleMeters.toInt()}m",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(8.dp)
            )
        }

        // Solution Summary Card
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "RANGE: ${String.format(Locale.US, "%.1f m", state.targetVector.distanceM)}",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "AZM (MAG): ${String.format(Locale.US, "%.1f°", state.targetVector.bearingMagDeg)}",
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "ΔH: ${String.format(Locale.US, "%+.1f m", state.targetVector.elevationDeltaM)}",
                        color = Color(0xFF94A3B8)
                    )
                }

                when (val res = state.solveResult) {
                    is SolveResult.Solved -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "REQUIRED ELEV: ${String.format(Locale.US, "%.1f°", res.solution.launchAngleDeg)}",
                                    color = Color(0xFF22C55E),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 18.sp
                                )
                                Text(
                                    "TOF: ${String.format(Locale.US, "%.2fs", res.solution.flightTimeSec)} • Apex: ${String.format(Locale.US, "%.1fm", res.solution.apexHeightM)}",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                            }
                            Button(onClick = onGoToSight) {
                                Text("OPEN SIGHT HUD")
                            }
                        }
                    }
                    is SolveResult.OutOfRange -> {
                        Text(
                            "OUT OF RANGE (Max: ${String.format(Locale.US, "%.1f m", res.maxReachableRangeM)} at ${String.format(Locale.US, "%.1f°", res.bestAngleDeg)}). Increase v0 in Setup.",
                            color = Color(0xFFEF4444),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    is SolveResult.InvalidInput -> {
                        Text(res.reason, color = Color(0xFFEF4444), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun SightingHudScreen(
    state: SightingUiState,
    onTare: () -> Unit
) {
    val solved = state.solveResult as? SolveResult.Solved
    val targetElev = solved?.solution?.launchAngleDeg ?: 45.0
    val targetAz = state.targetVector.bearingMagDeg

    val liveElev = state.orientation.elevationDeg
    val liveAz = state.orientation.azimuthDeg
    val liveRoll = state.orientation.rollDeg

    val elevError = liveElev - targetElev
    val azError = ((liveAz - targetAz + 540.0) % 360.0) - 180.0

    val fullLock = state.isElevationLocked && state.isAzimuthLocked

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Lock Banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (fullLock) Color(0xFF14532D) else Color(0xFF1E293B),
                    RoundedCornerShape(10.dp)
                )
                .border(
                    2.dp,
                    if (fullLock) Color(0xFF22C55E) else Color(0xFF334155),
                    RoundedCornerShape(10.dp)
                )
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (fullLock) "TARGET SOLUTION LOCKED" else "ALIGN ELEVATION & AZIMUTH",
                color = if (fullLock) Color(0xFF4ADE80) else Color(0xFFE2E8F0),
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        if (state.orientation.isMagAnomaly || state.orientation.isMagLowAccuracy) {
            Text(
                text = "⚠ MAGNETIC INTERFERENCE DETECTED (${state.orientation.magneticFieldMicroTesla.toInt()} µT) — Keep phone clear of steel pipes or wave in Figure-8.",
                color = Color(0xFFFBBF24),
                fontSize = 12.sp
            )
        }

        // Visual Bubble / Crosshair Sighting Reticle
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF0F172A), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val ringR = min(cx, cy) * 0.72f

                // Outer reference ring
                drawCircle(
                    color = if (fullLock) Color(0xFF22C55E) else Color(0xFF38BDF8),
                    radius = ringR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 4f)
                )
                // Inner bullseye target zone
                drawCircle(
                    color = Color(0xFF22C55E).copy(alpha = 0.35f),
                    radius = 28f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 3f)
                )
                drawLine(Color(0xFF334155), Offset(cx - ringR, cy), Offset(cx + ringR, cy), 2f)
                drawLine(Color(0xFF334155), Offset(cx, cy - ringR), Offset(cx, cy + ringR), 2f)

                // Live error pip (Azimuth = X offset, Elevation = Y offset)
                val pxPerDeg = ringR / 15f
                val pipX = (cx + (azError.toFloat() * pxPerDeg)).coerceIn(cx - ringR, cx + ringR)
                val pipY = (cy + (elevError.toFloat() * pxPerDeg)).coerceIn(cy - ringR, cy + ringR)

                drawCircle(
                    color = if (fullLock) Color(0xFF22C55E) else Color(0xFFF97316),
                    radius = 18f,
                    center = Offset(pipX, pipY)
                )
            }
        }

        // Numeric Telemetry Cards
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TelemetryCard(
                modifier = Modifier.weight(1f),
                title = "ELEVATION",
                targetVal = String.format(Locale.US, "%.1f°", targetElev),
                liveVal = String.format(Locale.US, "%.1f°", liveElev),
                deltaVal = String.format(Locale.US, "%+.1f°", elevError),
                isLocked = state.isElevationLocked
            )
            TelemetryCard(
                modifier = Modifier.weight(1f),
                title = "AZIMUTH (MAG)",
                targetVal = String.format(Locale.US, "%.1f°", targetAz),
                liveVal = String.format(Locale.US, "%.1f°", liveAz),
                deltaVal = String.format(Locale.US, "%+.1f°", azError),
                isLocked = state.isAzimuthLocked
            )
        }

        // Cant & Tare Footer
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CANT (ROLL): ${String.format(Locale.US, "%+.1f°", liveRoll)}",
                color = if (state.isCantLevel) Color(0xFF94A3B8) else Color(0xFFFBBF24),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            OutlinedButton(onClick = onTare) {
                Text("ZERO / TARE LEVEL")
            }
        }
    }
}

@Composable
fun TelemetryCard(
    modifier: Modifier = Modifier,
    title: String,
    targetVal: String,
    liveVal: String,
    deltaVal: String,
    isLocked: Boolean
) {
    val borderCol = if (isLocked) Color(0xFF22C55E) else Color(0xFF1E293B)
    Column(
        modifier = modifier
            .background(Color(0xFF111827), RoundedCornerShape(10.dp))
            .border(2.dp, borderCol, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text("TGT: $targetVal", color = Color(0xFF38BDF8), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        Text(
            liveVal,
            color = if (isLocked) Color(0xFF4ADE80) else Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = FontFamily.Monospace
        )
        Text("ERR: $deltaVal", color = Color(0xFF94A3B8), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun SetupAndCalibrationScreen(
    state: SightingUiState,
    onUpdateProjectile: (ProjectileSpec) -> Unit,
    onUpdateEnvironment: (EnvironmentSpec) -> Unit,
    onToggleHighArc: (Boolean) -> Unit,
    onTare: () -> Unit,
    onResetCal: () -> Unit,
    onRescanAssets: () -> Unit
) {
    var speedText by remember(state.projectile.muzzleSpeedMps) {
        mutableStateOf(state.projectile.muzzleSpeedMps.toString())
    }
    var massText by remember(state.projectile.massKg) {
        mutableStateOf(state.projectile.massKg.toString())
    }
    var cdText by remember(state.projectile.dragCoefficient) {
        mutableStateOf(state.projectile.dragCoefficient.toString())
    }
    var windText by remember(state.environment.rangeWindMps) {
        mutableStateOf(state.environment.rangeWindMps.toString())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("PROJECTILE & LAUNCHER PARAMETERS", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)

        OutlinedTextField(
            value = speedText,
            onValueChange = {
                speedText = it
                it.toDoubleOrNull()?.let { v -> onUpdateProjectile(state.projectile.copy(muzzleSpeedMps = v)) }
            },
            label = { Text("Muzzle Velocity v0 (m/s)") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = massText,
                onValueChange = {
                    massText = it
                    it.toDoubleOrNull()?.let { m -> onUpdateProjectile(state.projectile.copy(massKg = m)) }
                },
                label = { Text("Ball Mass (kg)") },
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = cdText,
                onValueChange = {
                    cdText = it
                    it.toDoubleOrNull()?.let { cd -> onUpdateProjectile(state.projectile.copy(dragCoefficient = cd)) }
                },
                label = { Text("Drag Coeff (Cd)") },
                modifier = Modifier.weight(1f)
            )
        }

        OutlinedTextField(
            value = windText,
            onValueChange = {
                windText = it
                it.toDoubleOrNull()?.let { w -> onUpdateEnvironment(state.environment.copy(rangeWindMps = w)) }
            },
            label = { Text("Range Wind (+Tailwind / -Headwind m/s)") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Trajectory Arc Mode (High Lofted vs Low Direct)", color = Color.White, fontSize = 13.sp)
            Switch(checked = state.searchHighArc, onCheckedChange = onToggleHighArc)
        }

        HorizontalDivider(color = Color(0xFF1E293B))

        Text("SENSOR CALIBRATION", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onTare, modifier = Modifier.weight(1f)) {
                Text("Tare Current Level")
            }
            OutlinedButton(onClick = onResetCal, modifier = Modifier.weight(1f)) {
                Text("Reset Offsets")
            }
        }

        HorizontalDivider(color = Color(0xFF1E293B))

        Text("OFFLINE DATA STORAGE", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
        Text(
            "SRTM .hgt Elevation Tiles Detected: ${state.srtmTileCount}\n" +
                "MBTiles Map Package: ${if (state.offlineMapPath != null) "Loaded" else "Not found (Using Tactical Grid)"}\n" +
                "Folder: /Android/data/com.ballisticsight/files/",
            color = Color(0xFF94A3B8),
            fontSize = 12.sp
        )
        OutlinedButton(onClick = onRescanAssets) {
            Text("Rescan Offline Folder")
        }
    }
}
