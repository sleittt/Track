package com.example.track.data

import android.content.Context
import android.content.SharedPreferences
import com.example.track.Config
import com.example.track.location.Geo
import com.example.track.model.PassRecord
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Хранение на телефоне (переживает перезапуск приложения и отсутствие связи):
 *  - route.csv    — точки маршрута текущей смены (дописываются по одной);
 *  - passes.json  — проходы: неотправленные (очередь на сервер) + последние отправленные;
 *  - prefs        — флаг смены, выученные координаты меток.
 */
object Repo {
    private lateinit var routeFile: File
    private lateinit var passFile: File
    private lateinit var prefs: SharedPreferences
    @Volatile private var inited = false

    private const val K_ACTIVE = "shift_active"
    private const val K_SHIFT_START = "shift_start"
    private const val K_BEACON_POS = "beacon_positions"
    private const val K_DASH_VEHICLE = "dash_vehicle_uuid"
    private const val K_BOARD = "board_number"

    /** Выученные позиции меток: Minor -> (lat, lon, число усреднённых проходов). */
    private val learned = HashMap<Int, Triple<Double, Double, Int>>()

    @Synchronized
    fun init(context: Context) {
        if (inited) return
        val app = context.applicationContext
        routeFile = File(app.filesDir, "route.csv")
        passFile = File(app.filesDir, "passes.json")
        prefs = app.getSharedPreferences("tracker", Context.MODE_PRIVATE)
        loadBeaconPositions()
        val savedVehicle = prefs.getString(K_DASH_VEHICLE, null)
        Config.ERA_VEHICLES.firstOrNull { it.uuid == savedVehicle }
            ?.let { TrackerState.selectedVehicle.value = it }

        // номер борта подставляем сохранённый, но окно входа показываем ВСЕГДА
        TrackerState.boardNumber.value = prefs.getInt(K_BOARD, 0)
        TrackerState.boardNeeded.value = true


        val active = prefs.getBoolean(K_ACTIVE, false)
        TrackerState.recording.value = active
        TrackerState.shiftStart.value = prefs.getLong(K_SHIFT_START, 0L)
        // маршрут поднимаем с диска, только если смена ещё идёт
        val pts = if (active) loadRoute() else emptyList()
        TrackerState.route.value = pts
        TrackerState.distanceM.value = Geo.distance(pts)
        TrackerState.passes.value = loadPasses()
        updatePending()
        inited = true
        if (!active) clearFinishedShift()
    }

    /**
     * Приложение открыли заново, а смена уже закончена — экран начинается с чистого листа:
     * без прошлого маршрута, проходов, загруженного трека и положения карты.
     * Неотправленные проходы НЕ удаляются — они остаются в очереди на сервер.
     * (Маршрут прошлой смены уже сохранён в Загрузки при её завершении.)
     */
    @Synchronized
    fun clearFinishedShift() {
        if (isShiftActive()) return
        routeFile.delete()
        TrackerState.route.value = emptyList()
        TrackerState.distanceM.value = 0f
        TrackerState.shiftStart.value = System.currentTimeMillis()  // список проходов смены пуст
        TrackerState.rejectedFixes.value = 0
        TrackerState.imported.value = emptyList()
        TrackerState.importedMarks.value = emptyList()
        TrackerState.mapCenter = null
        TrackerState.mapZoom = null
    }

    // ================= Смена =================

    /** Экран «Приборы»: выбрать машину и запомнить выбор. */
    fun selectVehicle(v: Config.EraVehicle) {
        TrackerState.selectedVehicle.value = v
        prefs.edit().putString(K_DASH_VEHICLE, v.uuid).apply()
    }

    fun isShiftActive(): Boolean = prefs.getBoolean(K_ACTIVE, false)

    fun setShiftActive(active: Boolean) {
        prefs.edit().putBoolean(K_ACTIVE, active).apply()
        TrackerState.recording.value = active
    }

    /** Сохранить введённый номер борта и убрать окно входа. */
fun setBoardNumber(board: Int) {
        prefs.edit().putInt(K_BOARD, board).apply()
        TrackerState.boardNumber.value = board
        TrackerState.boardNeeded.value = false
    }



    /** Новая смена: чистим маршрут. Проходы не трогаем — неотправленные должны уйти на сервер. */
    @Synchronized
    fun startNewShift(now: Long) {
        routeFile.delete()
        TrackerState.route.value = emptyList()
        TrackerState.distanceM.value = 0f
        TrackerState.shiftStart.value = now
        prefs.edit().putLong(K_SHIFT_START, now).apply()
    }

    // ================= Маршрут =================

    @Synchronized
    fun appendPoint(p: TrackPoint) {
        try {
            routeFile.appendText("${p.timeMs},${p.lat},${p.lon},${p.source.name}\n")
        } catch (e: Exception) {
            TrackerState.log("ошибка записи маршрута: ${e.message}")
        }
        val list = TrackerState.route.value
        // точки по меткам приходят задним числом (время пика), поэтому вставка по времени
        val newList = if (list.isEmpty() || list.last().timeMs <= p.timeMs) list + p
        else (list + p).sortedBy { it.timeMs }
        TrackerState.route.value = newList
        TrackerState.distanceM.value = Geo.distance(newList)
    }

    private fun loadRoute(): List<TrackPoint> {
        if (!routeFile.exists()) return emptyList()
        return try {
            routeFile.readLines().mapNotNull { line ->
                val p = line.split(",")
                if (p.size < 3) return@mapNotNull null
                val t = p[0].toLongOrNull() ?: return@mapNotNull null
                val lat = p[1].toDoubleOrNull() ?: return@mapNotNull null
                val lon = p[2].toDoubleOrNull() ?: return@mapNotNull null
                val src = if (p.getOrNull(3) == PointSource.BEACON.name) PointSource.BEACON
                else PointSource.GPS
                TrackPoint(t, lat, lon, src)
            }.sortedBy { it.timeMs }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ================= Проходы (очередь на сервер) =================

    @Synchronized
    fun addPass(r: PassRecord) {
        val list = listOf(r) + TrackerState.passes.value.filter { it.id != r.id }
        savePasses(trim(list))
        if (r.gpsOk) learnBeaconPosition(r)
    }

    /** Самые старые неотправленные — первыми. */
    @Synchronized
    fun unsent(limit: Int): List<PassRecord> =
        TrackerState.passes.value.asReversed().filter { !it.sent }.take(limit)

    @Synchronized
    fun markSent(ids: Set<Long>) {
        savePasses(trim(TrackerState.passes.value.map { if (it.id in ids) it.copy(sent = true) else it }))
    }

    private fun trim(list: List<PassRecord>): List<PassRecord> {
        var sentKept = 0
        return list.filter { p ->
            if (!p.sent) true else (sentKept++ < Config.KEEP_SENT_PASSES)
        }
    }

    private fun savePasses(list: List<PassRecord>) {
        TrackerState.passes.value = list
        updatePending()
        try {
            val arr = JSONArray()
            list.forEach { arr.put(toJson(it)) }
            val tmp = File(passFile.parentFile, passFile.name + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(passFile)
        } catch (e: Exception) {
            TrackerState.log("ошибка записи проходов: ${e.message}")
        }
    }

    private fun updatePending() {
        TrackerState.pendingCount.value = TrackerState.passes.value.count { !it.sent }
    }

    private fun loadPasses(): List<PassRecord> {
        if (!passFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(passFile.readText())
            (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun JSONObject.putOpt2(k: String, v: Double?) = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.optD(k: String): Double? = if (isNull(k)) null else optDouble(k)

    private fun toJson(r: PassRecord) = JSONObject().apply {
        put("id", r.id); put("minor", r.minor); put("mac", r.mac)
        put("deviceName", r.deviceName ?: JSONObject.NULL)
        put("entryTime", r.entryTime); put("peakRssi", r.peakRssi)
        put("peakTime", r.peakTime); put("exitTime", r.exitTime)
        putOpt2("entryLat", r.entryLat); putOpt2("entryLon", r.entryLon)
        putOpt2("peakLat", r.peakLat); putOpt2("peakLon", r.peakLon)
        putOpt2("exitLat", r.exitLat); putOpt2("exitLon", r.exitLon)
        put("gpsOk", r.gpsOk); put("sent", r.sent)
    }

    private fun fromJson(o: JSONObject) = PassRecord(
        id = o.getLong("id"),
        minor = o.getInt("minor"),
        mac = o.optString("mac"),
        deviceName = if (o.isNull("deviceName")) null else o.optString("deviceName"),
        entryTime = o.getLong("entryTime"),
        peakRssi = o.getInt("peakRssi"),
        peakTime = o.getLong("peakTime"),
        exitTime = o.getLong("exitTime"),
        entryLat = o.optD("entryLat"), entryLon = o.optD("entryLon"),
        peakLat = o.optD("peakLat"), peakLon = o.optD("peakLon"),
        exitLat = o.optD("exitLat"), exitLon = o.optD("exitLon"),
        gpsOk = o.optBoolean("gpsOk"),
        sent = o.optBoolean("sent")
    )

    // ================= Позиции меток =================

    /** Координаты метки: из Config, иначе выученные по проходам с рабочим GPS. */
    @Synchronized
    fun beaconPosition(minor: Int): Pair<Double, Double>? =
        Config.BEACON_POSITIONS[minor] ?: learned[minor]?.let { it.first to it.second }

    private fun learnBeaconPosition(r: PassRecord) {
        val lat = r.peakLat ?: return
        val lon = r.peakLon ?: return
        val old = learned[r.minor]
        learned[r.minor] = if (old == null) Triple(lat, lon, 1) else {
            val n = old.third.coerceAtMost(19)   // скользящее среднее по ~20 последним
            Triple((old.first * n + lat) / (n + 1), (old.second * n + lon) / (n + 1), n + 1)
        }
        val o = JSONObject()
        learned.forEach { (m, v) -> o.put(m.toString(), JSONArray(listOf(v.first, v.second, v.third))) }
        prefs.edit().putString(K_BEACON_POS, o.toString()).apply()
    }

    private fun loadBeaconPositions() {
        val s = prefs.getString(K_BEACON_POS, null) ?: return
        try {
            val o = JSONObject(s)
            o.keys().forEach { k ->
                val a = o.getJSONArray(k)
                learned[k.toInt()] = Triple(a.getDouble(0), a.getDouble(1), a.getInt(2))
            }
        } catch (_: Exception) {
        }
    }
}
