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
import com.example.track.data.TrackerState
import com.example.track.model.GpsInfo
import com.example.track.model.GpsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Единый источник позиции для всего приложения.
 *
 * Живёт как синглтон на весь процесс и НЕ пересоздаётся при переключении экранов или
 * начале/конце смены — поэтому GPS не «слетает» (не делает холодный старт) ни при
 * переходе «Карта → Приборы», ни при старте смены, ни при переключении машин.
 *
 * Всё время пишет в TrackerState:
 *  - currentLocation — последний ТОЧНЫЙ фикс (GPS ≤ GPS_MAX_ACCURACY_M) после фильтра отлётов;
 *  - approxLocation  — примерное место (Wi-Fi/вышки), если точного нет дольше порога;
 *  - gps             — индикатор (OK/NO_FIX/OFF, спутники, точность, возраст фикса).
 *
 * Смена (RouteRecorder) и маркер «я здесь» НЕ подписываются на GPS сами — они читают
 * currentLocation/approxLocation из TrackerState. Так источник один на всех и никуда
 * не пересоздаётся.
 */
object GpsHub {
    private var raw: RawGps? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tickJob: Job? = null

    @Synchronized
    fun ensure(context: Context) {
        startIfNeeded(context.applicationContext)
    }

    /**
     * Разрешения (например, геолокация) дали после старта — перезапускаем источник,
     * но только если он ещё не подписан. Если уже подписан и получает фиксы — это no-op:
     * повторный вызов при каждом входе на «Карту» НЕ пересоздаёт GPS и не сбрасывает его.
     */
    @Synchronized
    fun refresh(context: Context) {
        startIfNeeded(context.applicationContext)
    }

    @Synchronized
    private fun startIfNeeded(app: Context) {
        // уже подписан и работает — не трогаем, чтобы не сбрасывать GPS
        if (raw?.running == true) return
        raw?.stop()
        raw = null
        val r = RawGps(app)
        r.start()
        raw = r
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                raw?.publishTick()
                delay(1000)
            }
        }
        r.publishTick()
    }

    /** Последняя точная позиция (для восстановления маркера и getLastKnownLocation). */
    fun lastPrecise(): Location? = raw?.precise
    fun lastApprox(): Location? = raw?.approx

    /** Глобальный счётчик спутников — чтобы не дублировать GnssStatus в записи трека. */
    fun satellites(): Int = raw?.satellites ?: 0

    private class RawGps(context: Context) {
        private val context = context.applicationContext
        private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        private val filter = OutlierFilter<Location>()
        private var lastPrecise: Location? = null
        private var lastApprox: Location? = null
        private var lastPreciseAt = 0L
        private var lastApproxAt = 0L
        private var started = false
        var satellites: Int = 0
            private set

        val precise: Location? get() = lastPrecise
        val approx: Location? get() = lastApprox
        val running: Boolean get() = started

        private val listener = LocationListener { loc -> onLocation(loc) }
        private val approxListener = LocationListener { loc -> noteApprox(loc) }

        private val gnss = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var n = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) n++
                satellites = n
            }
            override fun onStopped() { satellites = 0 }
        }

        @SuppressLint("MissingPermission")
        fun start() {
            if (started) return
            started = true
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            } catch (e: Exception) {}
            try {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 1f, listener, Looper.getMainLooper())
            } catch (_: Exception) {}
            try {
                if (lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 2000L, 0f, approxListener, Looper.getMainLooper())
                }
            } catch (_: Exception) {}
            try {
                lm.registerGnssStatusCallback(context.mainExecutor, gnss)
            } catch (_: Exception) {}
        }

        fun stop() {
            if (!started) return
            started = false
            try { lm.removeUpdates(listener) } catch (_: Exception) {}
            try { lm.removeUpdates(approxListener) } catch (_: Exception) {}
            try { lm.unregisterGnssStatusCallback(gnss) } catch (_: Exception) {}
            satellites = 0
        }

        private fun noteApprox(loc: Location) {
            if (!loc.hasAccuracy() || loc.accuracy > Config.APPROX_MAX_ACCURACY_M) return
            if (loc.elapsedRealtimeAgeMillis > Config.APPROX_MAX_AGE_MS) return
            if (Config.REJECT_MOCK && loc.isMock) return
            lastApprox = loc
            lastApproxAt = SystemClock.elapsedRealtime()
            TrackerState.approxLocation.value = loc
        }

        private fun onLocation(loc: Location) {
            noteApprox(loc)
            // точный фикс (GPS) — основной; сетевой берём только если нет свежего GPS
            if (loc.provider == LocationManager.NETWORK_PROVIDER) {
                val prev = lastPrecise
                if (prev != null && SystemClock.elapsedRealtime() - lastPreciseAt <= Config.GPS_LOST_AFTER_MS) return
            }
            if (!loc.hasAccuracy() || loc.accuracy > Config.GPS_MAX_ACCURACY_M) return
            if (loc.elapsedRealtimeAgeMillis > Config.MAX_FIX_AGE_MS) return
            if (Config.REJECT_MOCK && loc.isMock) return

            val before = filter.rejected
            val accepted = filter.push(
                OutlierFilter.Sample(loc.time, loc.latitude, loc.longitude, loc.accuracy, loc)
            )
            if (filter.rejected > before) TrackerState.rejectedFixes.value = filter.rejected
            accepted.lastOrNull()?.let { fix ->
                lastPrecise = fix.ref
                lastPreciseAt = SystemClock.elapsedRealtime()
                TrackerState.currentLocation.value = fix.ref
            }
        }

        fun publishTick() {
            val now = SystemClock.elapsedRealtime()
            val enabled = try { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) } catch (_: Exception) { false }
            val age = if (lastPreciseAt == 0L) null else now - lastPreciseAt
            val approxFresh = lastApprox != null && now - lastApproxAt <= Config.APPROX_MAX_AGE_MS
            if (!approxFresh) TrackerState.approxLocation.value = null
            TrackerState.gps.value = GpsInfo(
                state = when {
                    !enabled -> GpsState.OFF
                    age != null && age <= Config.GPS_LOST_AFTER_MS -> GpsState.OK
                    else -> GpsState.NO_FIX
                },
                satellites = satellites,
                accuracyM = lastPrecise?.takeIf { it.hasAccuracy() }?.accuracy,
                lastFixAgeMs = age,
                approxAccuracyM = if (approxFresh) lastApprox?.accuracy else null
            )
        }
    }
}
