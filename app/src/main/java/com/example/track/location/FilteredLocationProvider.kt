package com.example.track.location

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.example.track.Config
import com.example.track.data.TrackerState
import com.example.track.model.GpsInfo
import com.example.track.model.GpsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.IMyLocationConsumer
import org.osmdroid.views.overlay.mylocation.IMyLocationProvider

/**
 * Источник позиции для синего маркера «я здесь».
 *  - Точная позиция (GPS ≤ 25 м) — после фильтра отлётов. Во время смены — ровно та,
 *    что пошла в маршрут (TrackerState.currentLocation), вне смены — свой OutlierFilter.
 *  - Если точной нет дольше GPS_LOST_AFTER_MS (например, внутри здания) — показываем
 *    ПРИМЕРНОЕ место по Wi-Fi/вышкам. osmdroid рисует вокруг маркера круг точности,
 *    так что видно, что это «где-то здесь ±N м». В маршрут примерное место не попадает.
 *  - Вне смены (сервис не работает) этот же класс обновляет индикатор GPS вверху экрана,
 *    чтобы место и статус GPS были видны сразу после открытия приложения.
 */
class FilteredLocationProvider(context: Context) : IMyLocationProvider {

    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var lastApproxAt = 0L
    private var lastApprox: Location? = null
    private var lastPrecise: Location? = null

    private val raw = GpsMyLocationProvider(context).apply {
        // кроме GPS и сети — системный fused (Wi-Fi + вышки + GPS), им пользуются «другие проги»
        try {
            addLocationSource(LocationManager.FUSED_PROVIDER)
        } catch (_: Exception) {
        }
    }
    private val filter = OutlierFilter<Location>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var consumer: IMyLocationConsumer? = null
    private var last: Location? = null
    private var lastPreciseAt = 0L

    private fun preciseStale() =
        SystemClock.elapsedRealtime() - lastPreciseAt > Config.GPS_LOST_AFTER_MS

    override fun startLocationProvider(myLocationConsumer: IMyLocationConsumer?): Boolean {
        consumer = myLocationConsumer
        job?.cancel()
        job = scope.launch {
            // вне смены: индикатор GPS ведём здесь (во время смены его ведёт RouteRecorder)
            launch {
                while (true) {
                    if (!TrackerState.recording.value) publishIdleGps()
                    delay(1000)
                }
            }
            // во время смены: данные сервиса
            launch {
                TrackerState.currentLocation.collect { loc ->
                    if (loc != null && TrackerState.recording.value) deliverPrecise(loc)
                }
            }
            launch {
                TrackerState.approxLocation.collect { loc ->
                    if (loc != null && TrackerState.recording.value && preciseStale()) deliver(loc)
                }
            }
        }
        // вне смены: сырой поток через тот же фильтр
        return raw.startLocationProvider { loc, _ ->
            if (loc == null || TrackerState.recording.value) return@startLocationProvider
            if (!loc.hasAccuracy()) return@startLocationProvider
            if (loc.accuracy <= Config.GPS_MAX_ACCURACY_M) {
                filter.push(
                    OutlierFilter.Sample(loc.time, loc.latitude, loc.longitude, loc.accuracy, loc)
                ).lastOrNull()?.let {
                    lastPrecise = it.ref
                    TrackerState.currentLocation.value = it.ref
                    deliverPrecise(it.ref)
                }
            } else if (loc.accuracy <= Config.APPROX_MAX_ACCURACY_M) {
                lastApprox = loc
                lastApproxAt = SystemClock.elapsedRealtime()
                TrackerState.approxLocation.value = loc
                if (preciseStale()) deliver(loc)
            }
        }
    }

    private fun publishIdleGps() {
        val now = SystemClock.elapsedRealtime()
        val enabled = try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            false
        }
        val preciseAge = if (lastPreciseAt == 0L) null else now - lastPreciseAt
        val approxFresh = lastApprox != null && now - lastApproxAt <= Config.APPROX_MAX_AGE_MS
        TrackerState.gps.value = GpsInfo(
            state = when {
                !enabled -> GpsState.OFF
                preciseAge != null && preciseAge <= Config.GPS_LOST_AFTER_MS -> GpsState.OK
                else -> GpsState.NO_FIX
            },
            satellites = 0,
            accuracyM = lastPrecise?.accuracy,
            lastFixAgeMs = preciseAge,
            approxAccuracyM = if (approxFresh) lastApprox?.accuracy else null
        )
    }

    private fun deliverPrecise(loc: Location) {
        lastPreciseAt = SystemClock.elapsedRealtime()
        deliver(loc)
    }

    private fun deliver(loc: Location) {
        last = loc
        consumer?.onLocationChanged(loc, this)
    }

    override fun stopLocationProvider() {
        raw.stopLocationProvider()
        job?.cancel()
        job = null
        consumer = null
    }

    override fun getLastKnownLocation(): Location? = last

    override fun destroy() {
        stopLocationProvider()
        raw.destroy()
        scope.cancel()
    }
}
