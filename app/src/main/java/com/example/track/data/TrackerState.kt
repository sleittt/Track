package com.example.track.data

import com.example.track.Config
import android.location.Location
import com.example.track.model.ActivePass
import com.example.track.model.GpsInfo
import com.example.track.model.NearbyBeacon
import com.example.track.model.PassMark
import com.example.track.model.PassRecord
import com.example.track.model.TrackPoint
import com.example.track.model.TelemetryStatus
import com.example.track.model.VehicleTelemetry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Живое состояние приложения. Сервис пишет, экран читает (collectAsState).
 * Всё, что должно пережить перезапуск, дублируется на диск в Repo.
 */
object TrackerState {
    // смена
    val recording = MutableStateFlow(false)
    val shiftStart = MutableStateFlow(0L)

    /** Номер борта (0 пока не введён). Виден как «ТС NNNN». */
    val boardNumber = MutableStateFlow(0)
    /** true — показывать диалог входа по борту. */
    val boardNeeded = MutableStateFlow(false)

    /** Температура в салоне, °C. null — данных нет (на карте показываем заглушку). */
    val cabinTempC = MutableStateFlow<Float?>(null)

    // маршрут
    val route = MutableStateFlow<List<TrackPoint>>(emptyList())
    val distanceM = MutableStateFlow(0f)
    val currentLocation = MutableStateFlow<Location?>(null)
    val gps = MutableStateFlow(GpsInfo())
    /** Экран «Приборы»: данные машины из API мониторинга (только API, не наш GPS). */
    val telemetry = MutableStateFlow<VehicleTelemetry?>(null)
    val telemetryStatus = MutableStateFlow(TelemetryStatus())
    /** Машина, данные которой показывает экран «Приборы» (выбор сохраняется в Repo). */
    val selectedVehicle = MutableStateFlow(Config.ERA_VEHICLES.first())
    /** Машина по ВВЕДЁННОМУ при входе борту — именно её температура на карте. */
    val boardVehicle = MutableStateFlow<Config.EraVehicle?>(null)
    /** Примерное место (Wi-Fi/вышки) — только для показа на карте, в маршрут не идёт. */
    val approxLocation = MutableStateFlow<Location?>(null)
    /** Сколько GPS-точек отброшено как отлёты за время работы. */
    val rejectedFixes = MutableStateFlow(0)

    // метки
    val bleOn = MutableStateFlow(false)
    val blePackets = MutableStateFlow(0L)
    val nearby = MutableStateFlow<Map<Int, NearbyBeacon>>(emptyMap())
    val activePasses = MutableStateFlow<Map<Int, ActivePass>>(emptyMap())
    /** Все сохранённые проходы, новые первыми (отправленные и ожидающие). */
    val passes = MutableStateFlow<List<PassRecord>>(emptyList())

    // связь
    val online = MutableStateFlow(false)
    val pendingCount = MutableStateFlow(0)
    val lastSync = MutableStateFlow<String?>(null)

    // экран: что должно пережить закрытие/открытие приложения во время смены
    /** Трек, загруженный для сравнения. */
    val imported = MutableStateFlow<List<TrackPoint>>(emptyList())
    /** Метки на загруженном пути (📍 с номером). */
    val importedMarks = MutableStateFlow<List<PassMark>>(emptyList())
    /** Где была карта (центр и масштаб). */
    @Volatile var mapCenter: Pair<Double, Double>? = null
    @Volatile var mapZoom: Double? = null

    // лента событий для диагностики
    val events = MutableStateFlow<List<String>>(emptyList())

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun log(msg: String) {
        val line = synchronized(timeFmt) { timeFmt.format(Date()) } + " " + msg
        events.value = (events.value + line).takeLast(20)
    }

    fun shortTime(t: Long): String = synchronized(timeFmt) { timeFmt.format(Date(t)) }
}
