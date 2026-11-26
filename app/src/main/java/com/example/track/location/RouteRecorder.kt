package com.example.track.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import com.example.track.Config
import com.example.track.data.Repo
import com.example.track.data.TrackerState
import com.example.track.model.Fix
import com.example.track.model.GpsInfo
import com.example.track.model.GpsState
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint

/**
 * Запись пройденного маршрута по GPS. Фильтрация перенесена из TrackRecorderService (Track):
 * отсев неточных фиксов, скачков вышки и шума на стоянке. Отлёты (физически невозможные
 * точки) ловит OutlierFilter: скорость, зона работы, подтверждение несколькими фиксами.
 * Дополнительно следит за здоровьем GPS: если фиксов нет GPS_LOST_AFTER_MS —
 * currentFix() возвращает null, и проходы меток пишутся без координат.
 */
class RouteRecorder(context: Context) {

    private val lm = context.getSystemService(LocationManager::class.java)
    private val mainExecutor = context.mainExecutor

    private var lastGpsFixTime = 0L
    private var lastFix: Location? = null          // последний ПРИНЯТЫЙ фикс
    private var lastAcceptedElapsed = 0L           // когда он принят (монотонные часы)
    private var committed: Location? = null        // последняя точка, ушедшая в трек
    private var candidate: Location? = null        // ждёт подтверждения движения
    private var satellites = 0
    private var started = false
    private var lastState: GpsState? = null

    private val filter = OutlierFilter<Location>()
    private var extraRejected = 0
    private var lastRejectLog = 0L

    private val listener = LocationListener { loc -> onLocation(loc) }

    // примерное место: системный «fused»-провайдер (Wi-Fi, вышки, GPS вместе)
    private val approxListener = LocationListener { loc -> noteApprox(loc) }
    private var lastApprox: Location? = null
    private var lastApproxElapsed = 0L

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var n = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) n++
            satellites = n
        }

        override fun onStopped() {
            satellites = 0
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        started = true
        committed = null
        candidate = null
        filter.reset()
        // при возобновлении смены продолжаем от последней точки маршрута
        TrackerState.route.value.lastOrNull { it.source == PointSource.GPS }?.let { p ->
            committed = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = p.lat; longitude = p.lon; time = p.timeMs
            }
        }
        try {
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper()
            )
        } catch (e: Exception) {
            TrackerState.log("GPS недоступен: ${e.message}")
        }
        try {
            lm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER, 2000L, 1f, listener, Looper.getMainLooper()
            )
        } catch (_: Exception) {
            // на части устройств сетевого провайдера нет — не страшно
        }
        try {
            if (lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.FUSED_PROVIDER, 2000L, 0f, approxListener, Looper.getMainLooper()
                )
            }
        } catch (_: Exception) {
        }
        try {
            lm.registerGnssStatusCallback(mainExecutor, gnssCallback)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        if (!started) return
        started = false
        lm.removeUpdates(listener)
        lm.removeUpdates(approxListener)
        lm.unregisterGnssStatusCallback(gnssCallback)
        satellites = 0
    }

    /** При остановке: дописать точку, которая ждала подтверждения. */
    fun flushCandidate() {
        candidate?.let { commit(it) }
        candidate = null
    }

    /** Текущие координаты, если GPS жив. null = «определение невозможно», работаем по меткам. */
    fun currentFix(): Fix? {
        val f = lastFix ?: return null
        val age = SystemClock.elapsedRealtime() - lastAcceptedElapsed
        return if (age <= Config.GPS_LOST_AFTER_MS) Fix(f.latitude, f.longitude, f.time) else null
    }

    /** Вызывается раз в ~0.5 с из сервиса: обновляет индикатор GPS. */
    fun tick() {
        val enabled = try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            false
        }
        val age = if (lastAcceptedElapsed == 0L) null
        else SystemClock.elapsedRealtime() - lastAcceptedElapsed
        val state = when {
            !enabled -> GpsState.OFF
            age != null && age <= Config.GPS_LOST_AFTER_MS -> GpsState.OK
            else -> GpsState.NO_FIX
        }
        if (state != lastState) {
            when (state) {
                GpsState.OK -> TrackerState.log("GPS: координаты есть")
                GpsState.NO_FIX -> TrackerState.log("GPS: нет координат — пишем только метки")
                GpsState.OFF -> TrackerState.log("GPS выключен в настройках — пишем только метки")
            }
            lastState = state
        }
        val approxFresh = lastApprox != null &&
                SystemClock.elapsedRealtime() - lastApproxElapsed <= Config.APPROX_MAX_AGE_MS
        if (!approxFresh) TrackerState.approxLocation.value = null
        TrackerState.gps.value = GpsInfo(
            state = state,
            satellites = satellites,
            accuracyM = lastFix?.takeIf { it.hasAccuracy() }?.accuracy,
            lastFixAgeMs = age,
            approxAccuracyM = if (approxFresh) lastApprox?.accuracy else null
        )
    }

    /** Любой фикс, даже грубый, годится как «примерное место» для экрана. */
    private fun noteApprox(loc: Location) {
        if (!loc.hasAccuracy() || loc.accuracy > Config.APPROX_MAX_ACCURACY_M) return
        if (loc.elapsedRealtimeAgeMillis > Config.APPROX_MAX_AGE_MS) return
        if (Config.REJECT_MOCK && loc.isMock) return
        lastApprox = loc
        lastApproxElapsed = SystemClock.elapsedRealtime()
        TrackerState.approxLocation.value = loc
    }

    private fun onLocation(loc: Location) {
        noteApprox(loc)
        if (loc.provider == LocationManager.GPS_PROVIDER) lastGpsFixTime = loc.time
        // свежий GPS важнее сетевого фикса
        if (loc.provider == LocationManager.NETWORK_PROVIDER &&
            loc.time - lastGpsFixTime < 5000
        ) return

        // неточный фикс — даже не рассматриваем
        if (!loc.hasAccuracy() || loc.accuracy > Config.GPS_MAX_ACCURACY_M) return

        // закэшированная старая позиция (частый источник отлёта на старте)
        if (loc.elapsedRealtimeAgeMillis > Config.MAX_FIX_AGE_MS) {
            noteRejected("устаревший фикс (${loc.elapsedRealtimeAgeMillis / 1000} с)")
            return
        }
        // подменённые координаты (Fake GPS)
        if (Config.REJECT_MOCK && loc.isMock) {
            noteRejected("подменённые координаты (mock)")
            return
        }
        // СКАЧОК ВЫШКИ: сетевой фикс, прыгнувший дальше 40 м от принятого положения
        val prev = lastFix
        if (prev != null && loc.provider == LocationManager.NETWORK_PROVIDER &&
            Geo.meters(prev.latitude, prev.longitude, loc.latitude, loc.longitude) > 40f
        ) return

        // главный фильтр отлётов: скорость + подтверждение несколькими фиксами
        val before = filter.rejected
        val teleportsBefore = filter.teleports
        val accepted = filter.push(
            OutlierFilter.Sample(loc.time, loc.latitude, loc.longitude, loc.accuracy, loc)
        )
        if (filter.rejected > before) publishRejected(filter.lastReason)
        if (filter.teleports > teleportsBefore) TrackerState.log(filter.lastReason ?: "новый участок")
        accepted.forEach { acceptFix(it.ref) }
    }

    private fun noteRejected(reason: String) {
        extraRejected++
        publishRejected(reason)
    }

    private fun publishRejected(reason: String?) {
        TrackerState.rejectedFixes.value = filter.rejected + extraRejected
        // в ленту не чаще раза в 10 с, чтобы не засорять
        val now = SystemClock.elapsedRealtime()
        if (reason != null && now - lastRejectLog > 10_000) {
            lastRejectLog = now
            TrackerState.log("отлёт отброшен: $reason")
        }
    }

    /** Фикс прошёл фильтр: он становится текущей позицией и идёт в логику записи из Track. */
    private fun acceptFix(loc: Location) {
        lastFix = loc
        lastAcceptedElapsed = SystemClock.elapsedRealtime()
        TrackerState.currentLocation.value = loc

        if (!TrackerState.recording.value) return

        val c = committed
        if (c == null) {                       // первая точка трека
            commit(loc)
            return
        }
        val cand = candidate
        if (cand == null) {                    // кандидата нет — решаем, движение ли это
            if (Geo.meters(c.latitude, c.longitude, loc.latitude, loc.longitude) >= 2.5f) {
                candidate = loc                // сдвинулись >2.5 м — запоминаем
            }
            return                             // иначе шум стоянки, игнор
        }
        if (Geo.meters(c.latitude, c.longitude, loc.latitude, loc.longitude) < 10f) {
            candidate = null                   // вернулись к подтверждённой — кандидат был вспышкой
        } else {
            commit(cand)                       // движение подтвердилось — кандидат в трек
            candidate = loc
        }
    }

    private fun commit(loc: Location) {
        Repo.appendPoint(TrackPoint(loc.time, loc.latitude, loc.longitude, PointSource.GPS))
        committed = loc
    }
}
