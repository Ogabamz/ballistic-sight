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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ballisticsight.core.ballistics.SolveResult
import com.ballisticsight.ui.MapTypes
import com.ballisticsight.ui.SightingUiState
import com.ballisticsight.ui.SightingViewModel
import com.ballisticsight.ui.TacticalMap
import com.ballisticsight.ui.WeaponPreset
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

// ---------- Colours ----------
private val BgDark = Color(0xFF0B1120)
private val Panel = Color(0xFF111827)
private val PanelEdge = Color(0xFF1E293B)
private val Accent = Color(0xFF38BDF8)
private val Good = Color(0xFF22C55E)
private val GoodText = Color(0xFF4ADE80)
private val Bad = Color(0xFFEF4444)
private val Warn = Color(0xFFFBBF24)
private val Muted = Color(0xFF94A3B8)

private fun fmt(pattern: String, vararg args: Any): String = String.format(Locale.US, pattern, *args)

class MainActivity : ComponentActivity() {
    private val viewModel: SightingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = Good,
                    background = BgDark,
                    surface = Panel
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

// =====================================================================
// App shell
// =====================================================================

@Composable
fun BallisticSightApp(viewModel: SightingViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) fetchLastLocation(context, viewModel)
    }
    val requestLocation: () -> Unit = {
        if (hasLocationPermission(context)) {
            fetchLastLocation(context, viewModel)
        } else {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    LaunchedEffect(Unit) {
        if (hasLocationPermission(context)) fetchLastLocation(context, viewModel)
    }

    // Vibrate when the aim is fully on target.
    val fullLock = state.isElevationLocked && state.isAzimuthLocked
    LaunchedEffect(fullLock) {
        if (fullLock) triggerHapticPulse(context)
    }

    if (!state.firstRunDone) {
        FirstRunGuide(
            state = state,
            onAllowLocation = requestLocation,
            onSetLevel = { viewModel.tareSensors() },
            onFinish = { viewModel.setFirstRunDone(true) }
        )
        return
    }

    // Open on the first step that is not done.
    var step by rememberSaveable { mutableIntStateOf(if (state.selectedPreset == null) 0 else 1) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var recenterSignal by remember { mutableIntStateOf(0) }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(
            state = state,
            onBack = { showSettings = false },
            onSetLevel = { viewModel.tareSensors() },
            onClearLevel = { viewModel.resetSensorCalibration() },
            onRescan = { viewModel.scanOfflineAssets() },
            onShowGuide = {
                showSettings = false
                viewModel.setFirstRunDone(false)
            }
        )
        return
    }

    BackHandler(enabled = step > 0) { step -= 1 }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F172A))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusStrip(state = state, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Muted)
                    }
                }
                StepBar(
                    current = step,
                    weaponDone = state.selectedPreset != null,
                    targetDone = state.hasTarget,
                    onSelect = { step = it }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BgDark)
                .padding(innerPadding)
        ) {
            when (step) {
                0 -> WeaponStep(
                    state = state,
                    onSelect = { viewModel.selectPreset(it) },
                    onSave = { preset, oldName -> viewModel.savePreset(preset, oldName) },
                    onDelete = { viewModel.deletePreset(it) },
                    onHighArc = { viewModel.setHighArc(it) },
                    onWind = { viewModel.setWind(it) },
                    onNext = { step = 1 }
                )
                1 -> TargetStep(
                    state = state,
                    recenterSignal = recenterSignal,
                    onTapTarget = { lat, lon -> viewModel.setTargetPoint(lat, lon) },
                    onMyLocation = {
                        requestLocation()
                        recenterSignal++
                    },
                    onMapType = { viewModel.setMapType(it) },
                    onAim = { step = 2 },
                    onChangeWeapon = { step = 0 }
                )
                else -> AimStep(
                    state = state,
                    onBackToTarget = { step = 1 },
                    onBackToWeapon = { step = 0 },
                    onSetLevel = { viewModel.tareSensors() }
                )
            }
        }
    }
}

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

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

// =====================================================================
// Status strip (GPS / Compass / Height data)
// =====================================================================

private data class StatusInfo(val label: String, val ok: Boolean, val okText: String, val fixText: String)

@Composable
fun StatusStrip(state: SightingUiState, modifier: Modifier = Modifier) {
    val compassOk = !(state.orientation.isMagAnomaly || state.orientation.isMagLowAccuracy)
    val items = listOf(
        StatusInfo(
            "GPS", state.hasGpsFix,
            "Your position is known" +
                (state.gpsAccuracyM?.let { " (accurate to about ${it.toInt()} m)" } ?: "") + ".",
            "The app does not know your position yet.\n\n" +
                "• Go outside with a clear view of the sky.\n" +
                "• Turn on Location in the phone settings.\n" +
                "• On the map, tap the location button (bottom right)."
        ),
        StatusInfo(
            "Compass", compassOk,
            "The compass is working well.",
            "The compass is not accurate.\n\n" +
                "• Move away from vehicles, metal and power lines.\n" +
                "• Move the phone in a figure 8, three times."
        ),
        StatusInfo(
            "Height data", state.srtmTileCount > 0,
            "Height files found: ${state.srtmTileCount}. The app uses the real height of the ground.",
            "No height files found. The app takes the target as the same height as you. " +
                "This can make the aim wrong on hills.\n\n" +
                "To fix: copy SRTM .hgt files into this folder on the phone:\n" +
                "${state.dataFolderPath}/srtm/\n\nThen open Settings and tap \"Check for files again\"."
        )
    )
    var open by remember { mutableStateOf<StatusInfo?>(null) }

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (item.ok) Color(0xFF14532D) else Color(0xFF450A0A))
                    .clickable { open = item }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(9.dp)
                        .background(if (item.ok) Good else Bad, CircleShape)
                )
                Spacer(Modifier.width(6.dp))
                Text(item.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    open?.let { item ->
        AlertDialog(
            onDismissRequest = { open = null },
            confirmButton = { TextButton(onClick = { open = null }) { Text("OK") } },
            title = { Text(if (item.ok) "${item.label}: OK" else "${item.label}: needs attention") },
            text = { Text(if (item.ok) item.okText else item.fixText) }
        )
    }
}

// =====================================================================
// Step bar
// =====================================================================

@Composable
fun StepBar(current: Int, weaponDone: Boolean, targetDone: Boolean, onSelect: (Int) -> Unit) {
    val steps = listOf("1  Weapon" to weaponDone, "2  Target" to targetDone, "3  Aim" to false)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        steps.forEachIndexed { i, (label, done) ->
            val selected = i == current
            Row(
                modifier = Modifier
                    .weight(1f)
                    .background(
                        if (selected) Accent else Panel,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelect(i) }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (done && !selected) {
                    Icon(Icons.Default.CheckCircle, null, tint = Good, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    label,
                    color = if (selected) BgDark else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }
    }
}

// =====================================================================
// Step 1: Weapon
// =====================================================================

@Composable
fun WeaponStep(
    state: SightingUiState,
    onSelect: (String) -> Unit,
    onSave: (WeaponPreset, String?) -> Unit,
    onDelete: (String) -> Unit,
    onHighArc: (Boolean) -> Unit,
    onWind: (Double) -> Unit,
    onNext: () -> Unit
) {
    var editing by remember { mutableStateOf<WeaponPreset?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Heading("Choose your weapon")

        if (state.presets.isEmpty()) {
            Text(
                "You have no saved weapons yet. Tap \"Add weapon\" to set one up. You do this one time only.",
                color = Muted, fontSize = 14.sp
            )
        }

        state.presets.sortedBy { it.name.lowercase() }.forEach { p ->
            val selected = p.name == state.selectedPresetName
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Panel, RoundedCornerShape(12.dp))
                    .border(2.dp, if (selected) Good else PanelEdge, RoundedCornerShape(12.dp))
                    .clickable { onSelect(p.name) }
                    .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = selected, onClick = { onSelect(p.name) })
                Column(Modifier.weight(1f)) {
                    Text(p.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        "Speed ${trim(p.launchSpeedMps)} m/s  •  Weight ${trim(p.projectileMassKg)} kg  •  Width ${trim(p.projectileDiameterMm)} mm",
                        color = Muted, fontSize = 12.sp
                    )
                }
                IconButton(onClick = { editing = p }) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit ${p.name}", tint = Muted)
                }
                IconButton(onClick = { confirmDelete = p.name }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete ${p.name}", tint = Muted)
                }
            }
        }

        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Add, null)
            Spacer(Modifier.width(6.dp))
            Text("Add weapon")
        }

        HorizontalDivider(color = PanelEdge)

        Heading("Shot type")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceButton("High arc", state.searchHighArc, Modifier.weight(1f)) { onHighArc(true) }
            ChoiceButton("Flat shot", !state.searchHighArc, Modifier.weight(1f)) { onHighArc(false) }
        }
        Text(
            if (state.searchHighArc)
                "High arc: the round goes up high and drops onto the target. Use it to fire over cover."
            else
                "Flat shot: the round takes a lower, faster path to the target.",
            color = Muted, fontSize = 13.sp
        )

        HorizontalDivider(color = PanelEdge)

        Heading("Wind along the line of fire")
        val wind = state.environment.rangeWindMps
        Text(windText(wind), color = Color.White, fontWeight = FontWeight.Bold)
        Slider(
            value = wind.toFloat(),
            onValueChange = { onWind((Math.round(it * 2) / 2.0)) },
            valueRange = -15f..15f
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("← Wind in your face", color = Muted, fontSize = 12.sp)
            Text("Wind at your back →", color = Muted, fontSize = 12.sp)
        }
        TextButton(onClick = { onWind(0.0) }) { Text("No wind") }

        Spacer(Modifier.height(4.dp))
        BigButton(
            text = if (state.selectedPreset == null) "Choose a weapon to continue" else "Next: pick the target",
            enabled = state.selectedPreset != null,
            onClick = onNext
        )
    }

    if (adding || editing != null) {
        WeaponEditorDialog(
            existing = editing,
            existingNames = state.presets.map { it.name },
            onDismiss = { adding = false; editing = null },
            onSave = { preset ->
                onSave(preset, editing?.name)
                adding = false
                editing = null
            }
        )
    }

    confirmDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"$name\"?") },
            text = { Text("This removes the weapon from the list. You cannot undo this.") },
            confirmButton = {
                TextButton(onClick = { onDelete(name); confirmDelete = null }) { Text("Delete", color = Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}

private fun windText(w: Double): String = when {
    abs(w) < 0.25 -> "No wind"
    w < 0 -> "Wind in your face: ${trim(-w)} m/s"
    else -> "Wind at your back: ${trim(w)} m/s"
}

private fun trim(v: Double): String =
    if (v == Math.floor(v)) v.toLong().toString() else fmt("%.2f", v).trimEnd('0').trimEnd('.')

@Composable
fun WeaponEditorDialog(
    existing: WeaponPreset?,
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onSave: (WeaponPreset) -> Unit
) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var speed by remember { mutableStateOf(existing?.launchSpeedMps?.let { trim(it) } ?: "") }
    var mass by remember { mutableStateOf(existing?.projectileMassKg?.let { trim(it) } ?: "") }
    var width by remember { mutableStateOf(existing?.projectileDiameterMm?.let { trim(it) } ?: "") }
    var drag by remember { mutableStateOf(trim(existing?.dragCoefficient ?: WeaponPreset.DEFAULT_DRAG)) }
    var showAdvanced by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add weapon" else "Edit weapon") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Weapon name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                NumberField(speed, { speed = it }, "Launch speed (m/s)", "How fast the round leaves the barrel.")
                NumberField(mass, { mass = it }, "Round weight (kg)", "The weight of one round.")
                NumberField(width, { width = it }, "Round width (mm)", "The width of the round, eg 60 for a 60 mm round.")

                TextButton(onClick = { showAdvanced = !showAdvanced }) {
                    Text(if (showAdvanced) "Hide advanced ▲" else "Advanced ▼")
                }
                if (showAdvanced) {
                    NumberField(
                        drag, { drag = it }, "Air drag factor",
                        "How much the air slows the round. If you do not know it, keep ${trim(WeaponPreset.DEFAULT_DRAG)}."
                    )
                }
                error?.let { Text(it, color = Bad, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val n = name.trim()
                val s = speed.toDoubleOrNull()
                val m = mass.toDoubleOrNull()
                val w = width.toDoubleOrNull()
                val d = drag.toDoubleOrNull()
                error = when {
                    n.isEmpty() -> "Enter a weapon name."
                    n != existing?.name && existingNames.contains(n) -> "A weapon with this name already exists."
                    s == null || s <= 0 -> "Enter the launch speed."
                    m == null || m <= 0 -> "Enter the round weight."
                    w == null || w <= 0 -> "Enter the round width."
                    d == null || d <= 0 -> "The air drag factor must be more than 0."
                    else -> null
                }
                if (error == null) {
                    onSave(WeaponPreset(n, s!!, m!!, w!!, d!!))
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: String, help: String) {
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.replace(',', '.')) },
            label = { Text(label) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )
        Text(help, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
    }
}

// =====================================================================
// Step 2: Target
// =====================================================================

@Composable
fun TargetStep(
    state: SightingUiState,
    recenterSignal: Int,
    onTapTarget: (Double, Double) -> Unit,
    onMyLocation: () -> Unit,
    onMapType: (String) -> Unit,
    onAim: () -> Unit,
    onChangeWeapon: () -> Unit
) {
    val effectiveMapType =
        if (state.mapType == MapTypes.OFFLINE && state.offlineMapPath == null) MapTypes.MAP else state.mapType

    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            TacticalMap(
                modifier = Modifier.fillMaxSize(),
                launcher = state.launcherPoint,
                target = state.targetPoint,
                hasTarget = state.hasTarget,
                hasGpsFix = state.hasGpsFix,
                mapType = effectiveMapType,
                offlineMbtilesPath = state.offlineMapPath,
                recenterSignal = recenterSignal,
                onTap = onTapTarget
            )

            // Map type choice
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .background(Panel.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MapTypeChip("Map", effectiveMapType == MapTypes.MAP) { onMapType(MapTypes.MAP) }
                MapTypeChip("Satellite", effectiveMapType == MapTypes.SATELLITE) { onMapType(MapTypes.SATELLITE) }
                if (state.offlineMapPath != null) {
                    MapTypeChip("Offline", effectiveMapType == MapTypes.OFFLINE) { onMapType(MapTypes.OFFLINE) }
                }
            }

            // Hint
            Text(
                if (state.hasTarget) "Tap the map again to move the target." else "Tap the map to place the target.",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Panel.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )

            // Legend
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .background(Panel.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(10.dp).background(Good, CircleShape))
                Text(" You   ", color = Color.White, fontSize = 12.sp)
                Box(Modifier.size(10.dp).background(Bad, CircleShape))
                Text(" Target", color = Color.White, fontSize = 12.sp)
            }

            FloatingActionButton(
                onClick = onMyLocation,
                containerColor = Panel,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
            ) {
                Icon(Icons.Default.MyLocation, contentDescription = "Go to my position", tint = Accent)
            }
        }

        // Result panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Panel)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.selectedPreset == null) {
                Text("Choose a weapon first.", color = Warn, fontWeight = FontWeight.Bold)
                BigButton("Go to Step 1: Weapon", onClick = onChangeWeapon)
                return@Column
            }
            if (!state.hasTarget) {
                Text(
                    "Weapon: ${state.selectedPreset?.name}",
                    color = Muted, fontSize = 13.sp
                )
                Text("No target yet. Tap the map where the target is.", color = Color.White, fontSize = 15.sp)
                return@Column
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoBox("Distance", fmt("%.0f m", state.targetVector.distanceM), Modifier.weight(1f))
                InfoBox(
                    "Direction (compass)",
                    fmt("%03.0f°", state.targetVector.bearingMagDeg),
                    Modifier.weight(1f)
                )
                InfoBox(
                    "Height diff.",
                    if (state.targetVector.hasSrtmElevation)
                        fmt("%+.0f m", state.targetVector.elevationDeltaM)
                    else "Not known",
                    Modifier.weight(1f)
                )
            }

            when (val res = state.solveResult) {
                is SolveResult.Solved -> {
                    Text(
                        "Weapon: ${state.selectedPreset?.name}  •  Flight time ${fmt("%.1f", res.solution.flightTimeSec)} s",
                        color = Muted, fontSize = 13.sp
                    )
                    BigButton("Aim at this target", onClick = onAim)
                }
                is SolveResult.OutOfRange -> {
                    Text(
                        "Too far for ${state.selectedPreset?.name}. It can reach about ${fmt("%.0f", res.maxReachableRangeM)} m.",
                        color = Bad, fontWeight = FontWeight.Bold
                    )
                    Text("Pick a closer target, or choose another weapon.", color = Muted, fontSize = 13.sp)
                    OutlinedButton(onClick = onChangeWeapon, modifier = Modifier.fillMaxWidth()) {
                        Text("Change weapon")
                    }
                }
                is SolveResult.InvalidInput -> Text(res.reason, color = Bad)
            }
        }
    }
}

@Composable
private fun MapTypeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) BgDark else Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(if (selected) Accent else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
private fun InfoBox(title: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(BgDark, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Text(title, color = Muted, fontSize = 11.sp)
        Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

// =====================================================================
// Step 3: Aim
// =====================================================================

@Composable
fun AimStep(
    state: SightingUiState,
    onBackToTarget: () -> Unit,
    onBackToWeapon: () -> Unit,
    onSetLevel: () -> Unit
) {
    val solved = state.solveResult as? SolveResult.Solved
    if (solved == null) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Nothing to aim at yet.", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                when {
                    state.selectedPreset == null -> "Choose a weapon first."
                    !state.hasTarget -> "Place a target on the map first."
                    state.solveResult is SolveResult.OutOfRange -> "The target is too far for this weapon."
                    else -> (state.solveResult as? SolveResult.InvalidInput)?.reason ?: ""
                },
                color = Muted, textAlign = TextAlign.Center
            )
            if (state.selectedPreset == null) BigButton("Go to Step 1: Weapon", onClick = onBackToWeapon)
            else BigButton("Go to Step 2: Target", onClick = onBackToTarget)
        }
        return
    }

    val targetElev = solved.solution.launchAngleDeg
    val targetAz = state.targetVector.bearingMagDeg
    val liveElev = state.orientation.elevationDeg
    val liveAz = state.orientation.azimuthDeg
    val elevError = liveElev - targetElev
    val azError = ((liveAz - targetAz + 540.0) % 360.0) - 180.0
    val fullLock = state.isElevationLocked && state.isAzimuthLocked

    val upDown = when {
        state.isElevationLocked -> "✓ Angle is good"
        elevError < 0 -> "RAISE  ${fmt("%.1f", -elevError)}°"
        else -> "LOWER  ${fmt("%.1f", elevError)}°"
    }
    val leftRight = when {
        state.isAzimuthLocked -> "✓ Direction is good"
        azError < 0 -> "TURN RIGHT  ${fmt("%.0f", -azError)}°"
        else -> "TURN LEFT  ${fmt("%.0f", azError)}°"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Main instruction
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (fullLock) Color(0xFF14532D) else Panel, RoundedCornerShape(14.dp))
                .border(3.dp, if (fullLock) Good else PanelEdge, RoundedCornerShape(14.dp))
                .padding(vertical = 18.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (fullLock) {
                Text("ON TARGET", color = GoodText, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
                Text("Hold steady and fire.", color = Color.White, fontSize = 16.sp)
            } else {
                Text(
                    upDown,
                    color = if (state.isElevationLocked) GoodText else Color.White,
                    fontSize = if (state.isElevationLocked) 22.sp else 34.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    leftRight,
                    color = if (state.isAzimuthLocked) GoodText else Color.White,
                    fontSize = if (state.isAzimuthLocked) 22.sp else 34.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }

        if (!state.isCantLevel) {
            WarningLine("The phone is tilted to one side. Keep it straight.")
        }
        if (state.orientation.isMagAnomaly || state.orientation.isMagLowAccuracy) {
            WarningLine("Compass is not accurate. Move away from metal and move the phone in a figure 8.")
        }

        // Aiming circle
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF0F172A), RoundedCornerShape(12.dp))
                .border(1.dp, PanelEdge, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val ringR = min(cx, cy) * 0.8f
                drawCircle(
                    color = if (fullLock) Good else Accent,
                    radius = ringR, center = Offset(cx, cy), style = Stroke(width = 4f)
                )
                drawCircle(
                    color = Good.copy(alpha = 0.5f),
                    radius = 30f, center = Offset(cx, cy), style = Stroke(width = 3f)
                )
                drawLine(Color(0xFF334155), Offset(cx - ringR, cy), Offset(cx + ringR, cy), 2f)
                drawLine(Color(0xFF334155), Offset(cx, cy - ringR), Offset(cx, cy + ringR), 2f)
                val pxPerDeg = ringR / 15f
                val pipX = (cx + (azError.toFloat() * pxPerDeg)).coerceIn(cx - ringR, cx + ringR)
                val pipY = (cy + (elevError.toFloat() * pxPerDeg)).coerceIn(cy - ringR, cy + ringR)
                drawCircle(color = if (fullLock) Good else Color(0xFFF97316), radius = 20f, center = Offset(pipX, pipY))
            }
            Text(
                "Move the phone until the orange dot is in the centre.",
                color = Muted, fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(8.dp)
            )
        }

        // Small numbers
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallReadout("Aim angle", fmt("%.1f°", targetElev), "now ${fmt("%.1f°", liveElev)}", state.isElevationLocked, Modifier.weight(1f))
            SmallReadout("Direction", fmt("%03.0f°", targetAz), "now ${fmt("%03.0f°", (liveAz + 360) % 360)}", state.isAzimuthLocked, Modifier.weight(1f))
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${fmt("%.0f", state.targetVector.distanceM)} m  •  flight ${fmt("%.1f", solved.solution.flightTimeSec)} s  •  ${state.selectedPreset?.name ?: ""}",
                color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onSetLevel) { Text("Set level") }
        }
    }
}

@Composable
private fun SmallReadout(title: String, target: String, now: String, ok: Boolean, modifier: Modifier) {
    Column(
        modifier = modifier
            .background(Panel, RoundedCornerShape(10.dp))
            .border(2.dp, if (ok) Good else PanelEdge, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Text(title, color = Muted, fontSize = 11.sp)
        Text(target, color = if (ok) GoodText else Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(now, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun WarningLine(text: String) {
    Text(
        "⚠  $text",
        color = Warn,
        fontSize = 13.sp,
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF422006), RoundedCornerShape(8.dp))
            .padding(10.dp)
    )
}

// =====================================================================
// Settings
// =====================================================================

@Composable
fun SettingsScreen(
    state: SightingUiState,
    onBack: () -> Unit,
    onSetLevel: () -> Unit,
    onClearLevel: () -> Unit,
    onRescan: () -> Unit,
    onShowGuide: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text("Settings", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }

        Heading("Phone level")
        Text(
            "Put the phone on a flat, level surface. Then tap \"Set level\". Do this if the aim angle looks wrong.",
            color = Muted, fontSize = 14.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSetLevel, modifier = Modifier.weight(1f)) { Text("Set level") }
            OutlinedButton(onClick = onClearLevel, modifier = Modifier.weight(1f)) { Text("Clear level") }
        }

        HorizontalDivider(color = PanelEdge)
        Heading("Compass")
        Text(
            "If the compass light is red, move away from metal and vehicles. Then move the phone in a figure 8, three times.",
            color = Muted, fontSize = 14.sp
        )

        HorizontalDivider(color = PanelEdge)
        Heading("Offline files")
        Text(
            "Height files: ${state.srtmTileCount} found\n" +
                "Offline map: ${if (state.offlineMapPath != null) "found" else "not found"}\n\n" +
                "Put files in this folder on the phone:\n" +
                "${state.dataFolderPath}/srtm/  (height .hgt files)\n" +
                "${state.dataFolderPath}/maps/offline.mbtiles  (offline map)",
            color = Muted, fontSize = 13.sp
        )
        OutlinedButton(onClick = onRescan) { Text("Check for files again") }

        HorizontalDivider(color = PanelEdge)
        OutlinedButton(onClick = onShowGuide, modifier = Modifier.fillMaxWidth()) {
            Text("Show the setup guide again")
        }
    }
}

// =====================================================================
// First-run guide
// =====================================================================

@Composable
fun FirstRunGuide(
    state: SightingUiState,
    onAllowLocation: () -> Unit,
    onSetLevel: () -> Unit,
    onFinish: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var levelSet by remember { mutableStateOf(false) }
    val compassOk = !(state.orientation.isMagAnomaly || state.orientation.isMagLowAccuracy)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Setup  ${page + 1} of 3", color = Accent, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        when (page) {
            0 -> {
                Text("Welcome to BallisticSight", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "The app helps you aim in 3 steps:\n\n" +
                        "1.  Choose your weapon.\n" +
                        "2.  Tap the target on the map.\n" +
                        "3.  Point the phone until the screen says ON TARGET.\n\n" +
                        "First, the app needs your position.",
                    color = Color.White, fontSize = 16.sp
                )
                Text(
                    if (state.hasGpsFix) "✓ Position found." else "Position not found yet.",
                    color = if (state.hasGpsFix) GoodText else Muted
                )
                BigButton("Allow location", onClick = onAllowLocation)
            }
            1 -> {
                Text("Set the level", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "Put the phone flat on a level surface, for example a table. Then tap \"Set level\".",
                    color = Color.White, fontSize = 16.sp
                )
                if (levelSet) Text("✓ Level is set.", color = GoodText)
                BigButton("Set level", onClick = { onSetLevel(); levelSet = true })
            }
            else -> {
                Text("Check the compass", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "Hold the phone away from metal. Move it in a figure 8, three times.",
                    color = Color.White, fontSize = 16.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).background(if (compassOk) Good else Bad, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (compassOk) "Compass is good." else "Compass is not accurate yet. Keep moving the phone.",
                        color = if (compassOk) GoodText else Warn
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (page > 0) {
                OutlinedButton(onClick = { page-- }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Back") }
            }
            Button(
                onClick = { if (page < 2) page++ else onFinish() },
                modifier = Modifier.weight(1f).height(52.dp)
            ) { Text(if (page < 2) "Next" else "Finish") }
        }
        TextButton(onClick = onFinish, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Skip setup", color = Muted)
        }
    }
}

// =====================================================================
// Small shared pieces
// =====================================================================

@Composable
private fun Heading(text: String) {
    Text(text, color = Accent, fontWeight = FontWeight.Bold, fontSize = 16.sp)
}

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ChoiceButton(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, modifier = modifier.height(50.dp)) { Text(text, fontWeight = FontWeight.Bold) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier.height(50.dp)) { Text(text) }
    }
}
