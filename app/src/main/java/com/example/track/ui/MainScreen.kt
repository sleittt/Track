package com.example.track.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.track.data.TrackerState
import com.example.track.map.OfflineMap
import com.example.track.model.GpsState

internal val REQUIRED_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.BLUETOOTH_SCAN,
    Manifest.permission.BLUETOOTH_CONNECT,
    Manifest.permission.POST_NOTIFICATIONS
)


@Composable
fun MainScreen(vm: MainViewModel, outerPadding: PaddingValues = PaddingValues()) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    val recording by TrackerState.recording.collectAsState()
    val shiftStart by TrackerState.shiftStart.collectAsState()
    val route by TrackerState.route.collectAsState()
    val distance by TrackerState.distanceM.collectAsState()
    val gps by TrackerState.gps.collectAsState()
    val rejectedFixes by TrackerState.rejectedFixes.collectAsState()
    val bleOn by TrackerState.bleOn.collectAsState()
    val nearby by TrackerState.nearby.collectAsState()
    val active by TrackerState.activePasses.collectAsState()
    val allPasses by TrackerState.passes.collectAsState()
    val boardNumber by TrackerState.boardNumber.collectAsState()
    val cabinTemp by TrackerState.cabinTempC.collectAsState()
    val online by TrackerState.online.collectAsState()
    val pending by TrackerState.pendingCount.collectAsState()
    val lastSync by TrackerState.lastSync.collectAsState()
    val events by TrackerState.events.collectAsState()
    val mapState by OfflineMap.state.collectAsState()
    val message by vm.message.collectAsState()
    val imported by vm.importedPoints.collectAsState()
    val importedMarks by vm.importedMarks.collectAsState()

    val shiftPasses = remember(allPasses, shiftStart) {
        allPasses.filter { it.entryTime >= shiftStart }
    }

    // ---------- разрешения ----------
    fun granted(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun coreGranted() =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) && granted(Manifest.permission.BLUETOOTH_SCAN)

    var permsOk by remember { mutableStateOf(coreGranted()) }
    // для карты достаточно геолокации — Bluetooth для показа места не нужен
    var locationOk by remember { mutableStateOf(granted(Manifest.permission.ACCESS_FINE_LOCATION)) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permsOk = coreGranted()
        locationOk = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    LaunchedEffect(Unit) {
        if (REQUIRED_PERMISSIONS.any { !granted(it) }) permLauncher.launch(REQUIRED_PERMISSIONS)
    }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importTrack(it) }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    // ---------- карта ----------
    val layers = remember { MapLayers(context) }

    // место определяется сразу при открытии приложения, не дожидаясь начала смены
    LaunchedEffect(locationOk) {
        if (locationOk) {
            // дали разрешение — перезапускаем общий GPS-источник, чтобы он не стартовал пустым
            com.example.track.location.GpsHub.refresh(context)
            layers.myLocation.enableMyLocation()
            layers.myLocation.enableFollowLocation()
        }
    }
    DisposableEffect(Unit) {
        layers.mapView.onResume()
        onDispose {
            // запоминаем положение карты (сбросится, когда откроют экран после конца смены)
            val c = layers.mapView.mapCenter
            TrackerState.mapCenter = c.latitude to c.longitude
            TrackerState.mapZoom = layers.mapView.zoomLevelDouble
            layers.mapView.onPause()
        }
    }
    LaunchedEffect(route) { layers.showRoute(route) }
    LaunchedEffect(imported, importedMarks) { layers.showImported(imported, importedMarks) }
    LaunchedEffect(shiftPasses, active) { layers.showPasses(shiftPasses, active.values) }

    // отступы от системных панелей и нижней навигации задаёт AppRoot
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(outerPadding).padding(padding)) {

            StatusRow(
                recording, gps, bleOn, online, pending, boardNumber,
                onExit = { (context as? androidx.activity.ComponentActivity)?.let { vm.exitApp(it) } }
            )

            // ---------- карта ----------
            Box(Modifier.fillMaxWidth().weight(0.55f).clipToBounds()) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (layers.mapView.parent as? ViewGroup)?.removeView(layers.mapView)
                            addView(
                                layers.mapView,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (recording && gps.state != GpsState.OK) {
                    Text(
                        "Нет GPS — маршрут по меткам" +
                                if (gps.approxAccuracyM != null) "\nна карте примерное место" else "",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                            .background(ORANGE, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                // температура в салоне — правый верхний угол карты, показываем всегда
                // (данных нет — заглушка «—»)
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 8.dp, top = 8.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        "Температура в салоне",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        "\uD83C\uDF21 " + (cabinTemp?.let { "%.1f °C".format(it) } ?: "— °C"),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                // кнопка видна, только пока на карте загруженный путь
                if (imported.isNotEmpty() || importedMarks.isNotEmpty()) {
                    Button(
                        onClick = { vm.hideImported() },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 8.dp, top = 8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) { Text("Скрыть путь") }
                }
                Button(
                    onClick = {
                        layers.myLocation.myLocation?.let {
                            layers.mapView.controller.animateTo(it)
                        }
                        layers.myLocation.enableFollowLocation()
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 12.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    contentPadding = PaddingValues(0.dp)
                ) { Text("◎") }
            }

            // ---------- панель ----------
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(0.45f)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    if (recording) "Идёт смена" else "Смена не идёт",
                    color = if (recording) RED else GRAY,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "Пройдено ${"%.2f".format(distance / 1000f)} км · точек ${route.size} · проходов ${shiftPasses.size}" +
                            if (rejectedFixes > 0) " · отлётов отсеяно $rejectedFixes" else "",
                    style = MaterialTheme.typography.bodyMedium
                )

                var menuOpen by remember { mutableStateOf(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (recording) vm.stopShift()
                            else when {
                                !permsOk -> {
                                    permLauncher.launch(REQUIRED_PERMISSIONS)
                                    vm.say("Нужны разрешения: геолокация и Bluetooth")
                                }
                                !isLocationEnabled(context) ->
                                    vm.say("Включите геолокацию в настройках телефона")
                                else -> {
                                    if (!isBluetoothOn(context)) {
                                        vm.say("Bluetooth выключен — метки не отбиваются, пока его не включат")
                                    }
                                    vm.startShift()
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (recording) RED else GREEN
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (recording) "Закончить смену" else "Начать смену") }

                    Box {
                        OutlinedButton(onClick = { menuOpen = true }) { Text("Ещё") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (!mapState.bundled) {
                                DropdownMenuItem(
                                    text = { Text("Скачать карту Пензы") },
                                    enabled = online && !mapState.running,
                                    onClick = {
                                        menuOpen = false
                                        OfflineMap.downloadPenza(context, layers.mapView)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Отправить проходы сейчас") },
                                onClick = { menuOpen = false; vm.syncNow() }
                            )
                            DropdownMenuItem(
                                text = { Text("Сохранить маршрут (CSV)") },
                                onClick = { menuOpen = false; vm.exportRoute() }
                            )
                            DropdownMenuItem(
                                text = { Text("Сохранить проходы (JSON)") },
                                onClick = { menuOpen = false; vm.exportPasses() }
                            )
                            DropdownMenuItem(
                                text = { Text("Загрузить трек для сравнения") },
                                onClick = {
                                    menuOpen = false
                                    openFile.launch(
                                        arrayOf("text/comma-separated-values", "text/csv", "*/*")
                                    )
                                }
                            )
                        }
                    }
                }

                Text(mapStatusText(mapState), style = MaterialTheme.typography.bodySmall, color = GRAY)
                lastSync?.let {
                    Text("Сервер: $it", style = MaterialTheme.typography.bodySmall, color = GRAY)
                }
                Text(
                    nearbyText(nearby, active),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                events.takeLast(2).forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = GRAY, maxLines = 1)
                }

                HorizontalDivider()
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(shiftPasses.take(100), key = { it.id }) { PassRow(it) }
                }
            }
        }
    }
}

