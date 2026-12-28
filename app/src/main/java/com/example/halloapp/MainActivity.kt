package com.example.halloapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.halloapp.data.GeoEvent
import com.example.halloapp.data.GeoPoint
import com.example.halloapp.data.GeoStore
import com.example.halloapp.location.CurrentLocationHolder
import com.example.halloapp.location.GeoTrackingService
import com.example.halloapp.ui.GeoMapView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

class MainActivity : ComponentActivity() {

    private lateinit var store: GeoStore

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.any { it }
        if (granted && !hasBackgroundPermission()) {
            backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private val backgroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = GeoStore(File(filesDir, "geo"))

        if (!hasPermissions()) {
            permissionLauncher.launch(permissionsToAsk().toTypedArray())
        } else if (!hasBackgroundPermission()) {
            backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        GeoTrackingService.start(this)

        setContent {
            MaterialTheme {
                GeoAppScreen(
                    store = store,
                    hasPermissions = ::hasPermissions,
                    hasBackgroundPermission = ::hasBackgroundPermission,
                    requestPermissions = { permissionLauncher.launch(permissionsToAsk().toTypedArray()) },
                    requestBackgroundPermission = { backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                    onMark = { name -> GeoTrackingService.mark(this, name) },
                    onSaveAt = { lat, lon, name -> GeoTrackingService.savePointAt(this, lat, lon, name) },
                    onSavePoint = { id, name, enterRadius, exitRadius ->
                        store.updatePoint(id, name, enterRadius.toDouble(), exitRadius.toDouble())
                        GeoTrackingService.refreshPoints(this)
                    },
                    onDeletePoint = { id ->
                        store.deletePoint(id)
                        GeoTrackingService.refreshPoints(this)
                    },
                    onStartService = { GeoTrackingService.start(this) },
                    onStopService = { GeoTrackingService.stop(this) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        GeoTrackingService.refreshPoints(this)
    }

    private fun hasPermissions(): Boolean {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun hasBackgroundPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun permissionsToAsk(): MutableList<String> {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms
    }
}

@Composable
fun GeoAppScreen(
    store: GeoStore,
    hasPermissions: () -> Boolean,
    hasBackgroundPermission: () -> Boolean,
    requestPermissions: () -> Unit,
    requestBackgroundPermission: () -> Unit,
    onMark: (String) -> Unit,
    onSaveAt: (Double, Double, String) -> Unit,
    onSavePoint: (Long, String, Float, Float) -> Unit,
    onDeletePoint: (Long) -> Unit,
    onStartService: () -> Unit,
    onStopService: () -> Unit
) {
    var points by remember { mutableStateOf(store.loadPoints()) }
    var events by remember { mutableStateOf(store.loadEvents()) }
    var tracking by remember { mutableStateOf(true) }
    var tab by remember { mutableIntStateOf(0) }
    var showNameDialog by remember { mutableStateOf(false) }
    var pendingMapPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var locationIssue by remember { mutableStateOf<String?>(null) }
    var currentLat by remember { mutableStateOf<Double?>(null) }
    var currentLon by remember { mutableStateOf<Double?>(null) }
    var editingPointId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2000)
            points = store.loadPoints()
            events = store.loadEvents()
            currentLat = CurrentLocationHolder.lat
            currentLon = CurrentLocationHolder.lon
            locationIssue = when {
                !hasPermissions() -> null
                CurrentLocationHolder.gpsEnabled == false &&
                    CurrentLocationHolder.networkEnabled == false ->
                    "Standort ist deaktiviert. Bitte in den Android-Einstellungen den Standort (GPS) einschalten."
                CurrentLocationHolder.lastFixAt == null && tracking ->
                    "Noch keine Position empfangen. GPS-Signal wird gesucht… (draußen funktioniert es am besten)"
                else -> null
            }
        }
    }

    BackHandler(enabled = editingPointId != null) {
        editingPointId = null
    }
    BackHandler(enabled = editingPointId == null && tab != 0) {
        tab = 0
    }

    if (showNameDialog) {
        NameDialog(
            onConfirm = { name ->
                showNameDialog = false
                pendingMapPoint?.let { (lat, lon) ->
                    pendingMapPoint = null
                    onSaveAt(lat, lon, name)
                } ?: run {
                    if (hasPermissions()) onMark(name) else requestPermissions()
                }
            },
            onDismiss = {
                showNameDialog = false
                pendingMapPoint = null
            }
        )
    }

    Scaffold(
        floatingActionButton = {
            if (tab != 1) {
                ExtendedFloatingActionButton(
                    onClick = { showNameDialog = true }
                ) {
                    Text("Position markieren")
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (!hasPermissions()) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Standortberechtigung erforderlich. Tippe auf den Button, um sie zu erteilen.",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else if (!hasBackgroundPermission()) {
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Für Hintergrund-Logging „Immer erlauben“ für den Standort aktivieren.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = requestBackgroundPermission) {
                            Text("Erteilen")
                        }
                    }
                }
            }
            locationIssue?.let { message ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        message,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Punkte (${points.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Events (${events.size})") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Karte") })
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val editingPoint = points.firstOrNull { it.id == editingPointId }
                if (editingPoint != null) {
                    PointEditScreen(
                        point = editingPoint,
                        onSave = { name, enterRadius, exitRadius ->
                            onSavePoint(editingPoint.id, name, enterRadius, exitRadius)
                            editingPointId = null
                        },
                        onDelete = {
                            onDeletePoint(editingPoint.id)
                            editingPointId = null
                        },
                        onBack = { editingPointId = null }
                    )
                } else when (tab) {
                    0 -> PointsList(points, currentLat, currentLon, onEdit = { editingPointId = it })
                    1 -> EventsList(events)
                    else -> GeoMapView(
                        geoPoints = points,
                        modifier = Modifier.fillMaxSize(),
                        onSaveAt = { lat, lon ->
                            pendingMapPoint = lat to lon
                            showNameDialog = true
                        }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (tracking) "Tracking aktiv" else "Tracking gestoppt", style = MaterialTheme.typography.bodySmall)
                if (tracking) {
                    TextButton(onClick = { onStopService(); tracking = false }) {
                        Text("Tracking stoppen")
                    }
                } else {
                    TextButton(onClick = { onStartService(); tracking = true }) {
                        Text("Tracking starten")
                    }
                }
            }
        }
    }
}

@Composable
fun NameDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Position markieren") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name des Ortes") },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.ifBlank { "Punkt" }) },
            ) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        }
    )
}

@Composable
fun PointsList(
    points: List<GeoPoint>,
    currentLat: Double?,
    currentLon: Double?,
    onEdit: (Long) -> Unit
) {
    if (points.isEmpty()) {
        EmptyHint("Noch keine Punkte markiert. Tippe auf „Position markieren“.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(points.reversed(), key = { it.id }) { point ->
            val distanceText = if (currentLat != null && currentLon != null) {
                val d = GeoStore.distanceBetween(currentLat, currentLon, point.lat, point.lon)
                if (d <= point.enterRadiusMeters.toFloat()) {
                    "📍 im Geofence – %.0f m entfernt".format(d)
                } else {
                    "%.0f m entfernt".format(d)
                }
            } else {
                null
            }
            ListItem(
                headlineContent = { Text(point.name) },
                supportingContent = {
                    Column {
                        Text("%.5f / %.5f – %s".format(point.lat, point.lon, formatTime(point.createdAt)))
                        Text("In: ${point.enterRadiusMeters.toInt()} m · Out: ${point.exitRadiusMeters.toInt()} m")
                        distanceText?.let {
                            Text(
                                it,
                                color = if (it.startsWith("📍")) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                trailingContent = {
                    TextButton(onClick = { onEdit(point.id) }) {
                        Text("Bearbeiten")
                    }
                }
            )
            HorizontalDivider()
        }
    }
}

@Composable
fun PointEditScreen(
    point: GeoPoint,
    onSave: (String, Float, Float) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit
) {
    var name by remember { mutableStateOf(point.name) }
    var enterRadius by remember { mutableStateOf(point.enterRadiusMeters.toFloat()) }
    var exitRadius by remember { mutableStateOf(point.exitRadiusMeters.toFloat()) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Location löschen?") },
            text = { Text("„${point.name}“ wird endgültig gelöscht. Zugehörige Events bleiben erhalten.") },
            confirmButton = {
                TextButton(onClick = { showDeleteDialog = false; onDelete() }) {
                    Text("Löschen")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Abbrechen")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Location bearbeiten", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        RadiusSlider(label = "Radius Betreten (In)", value = enterRadius, onChange = { enterRadius = it })
        RadiusSlider(label = "Radius Verlassen (Out)", value = exitRadius, onChange = { exitRadius = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(name.ifBlank { "Punkt" }, enterRadius, exitRadius) }) {
                Text("Speichern")
            }
            TextButton(onClick = onBack) {
                Text("Abbrechen")
            }
        }
        OutlinedButton(
            onClick = { showDeleteDialog = true },
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            )
        ) {
            Text("Location löschen")
        }
    }
}

@Composable
private fun RadiusSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("${value.toInt()} m", style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = 10f..1000f,
            steps = 98,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsList(events: List<GeoEvent>) {
    var selectedDay by remember { mutableStateOf(Day.today()) }
    var selectedPointId by remember { mutableStateOf<Long?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    val locationOptions = remember(events) {
        events.sortedByDescending { it.timestamp }
            .distinctBy { it.pointId }
            .map { LocationOption(it.pointId, it.pointName) }
            .sortedBy { it.name }
    }
    val filteredEvents = remember(events, selectedDay, selectedPointId) {
        events.filter { event ->
            event.timestamp.toLocalDay() == selectedDay &&
                (selectedPointId == null || event.pointId == selectedPointId)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LocationFilter(
            options = locationOptions,
            selectedPointId = selectedPointId,
            onSelect = { selectedPointId = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { selectedDay = selectedDay.plusDays(-1) },
                modifier = Modifier.semantics { contentDescription = "Vorheriger Tag" }
            ) {
                Text("←")
            }
            OutlinedButton(
                onClick = { showDatePicker = true },
                modifier = Modifier.weight(1f)
            ) {
                Text(selectedDay.format(), maxLines = 1)
            }
            OutlinedButton(
                onClick = { selectedDay = selectedDay.plusDays(1) },
                modifier = Modifier.semantics { contentDescription = "Nächster Tag" }
            ) {
                Text("→")
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (filteredEvents.isEmpty()) {
                EmptyHint(
                    if (events.isEmpty()) {
                        "Noch keine Events. Nähere dich einem markierten Punkt (< 50 m) und entferne dich wieder (> 100 m)."
                    } else {
                        "Keine Events für diese Auswahl."
                    }
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filteredEvents.reversed(), key = { it.id }) { event ->
                        val typeText = if (event.type == "enter") "Betreten" else "Verlassen"
                        ListItem(
                            headlineContent = { Text("$typeText – ${event.pointName}") },
                            supportingContent = {
                                Text(
                                    "%.0f m – %s".format(event.distance, formatTime(event.timestamp))
                                )
                            }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedDay.toDatePickerMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let {
                            selectedDay = it.toDatePickerDay()
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("Übernehmen")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Abbrechen")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

private data class LocationOption(
    val id: Long,
    val name: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocationFilter(
    options: List<LocationOption>,
    selectedPointId: Long?,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = options.firstOrNull { it.id == selectedPointId }?.name ?: "Alle Locations"

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Location") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text("Alle Locations") },
                onClick = {
                    onSelect(null)
                    expanded = false
                }
            )
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        onSelect(option.id)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun EmptyHint(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, modifier = Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

private data class Day(
    val year: Int,
    val month: Int,
    val dayOfMonth: Int,
) {
    fun plusDays(amount: Int): Day {
        val calendar = GregorianCalendar(year, month - 1, dayOfMonth)
        calendar.add(Calendar.DAY_OF_MONTH, amount)
        return calendar.toDay()
    }

    fun toDatePickerMillis(): Long = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(year, month - 1, dayOfMonth)
    }.timeInMillis

    fun format(): String = String.format(
        Locale.getDefault(),
        "%02d.%02d.%04d",
        dayOfMonth,
        month,
        year
    )

    companion object {
        fun today(): Day = System.currentTimeMillis().toLocalDay()
    }
}

private fun Long.toLocalDay(): Day = GregorianCalendar().apply {
    timeInMillis = this@toLocalDay
}.toDay()

private fun Long.toDatePickerDay(): Day = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
    timeInMillis = this@toDatePickerDay
}.toDay()

private fun Calendar.toDay(): Day = Day(
    year = get(Calendar.YEAR),
    month = get(Calendar.MONTH) + 1,
    dayOfMonth = get(Calendar.DAY_OF_MONTH)
)

private val timeFormat = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())

private fun formatTime(millis: Long): String = timeFormat.format(Date(millis))
