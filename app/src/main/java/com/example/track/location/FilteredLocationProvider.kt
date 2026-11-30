package com.example.track.location

import android.content.Context
import android.location.Location
import com.example.track.data.TrackerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.osmdroid.views.overlay.mylocation.IMyLocationConsumer
import org.osmdroid.views.overlay.mylocation.IMyLocationProvider

/**
 * Источник позиции для синего маркера «я здесь» — ЧИТАТЕЛЬ TrackerState.
 *
 * Сам GPS НЕ регистрирует. Единый источник — GpsHub (синглтон на весь процесс), который
 * постоянно пишет currentLocation / approxLocation / gps. Поэтому переключение экранов,
 * старт/конец смены и переключение машин НЕ пересоздают GPS — местоположение не «слетает»
 * и не делает холодный старт. Здесь только подписка на текущие значения и проброс их в osmdroid.
 */
class FilteredLocationProvider(context: Context) : IMyLocationProvider {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var consumer: IMyLocationConsumer? = null
    private var last: Location? = null

    override fun startLocationProvider(myLocationConsumer: IMyLocationConsumer?): Boolean {
        consumer = myLocationConsumer
        job?.cancel()
        job = scope.launch {
            // точная позиция (после фильтра отлётов в GpsHub)
            TrackerState.currentLocation.collect { loc ->
                if (loc != null) deliverPrecise(loc)
            }
        }
        // если точной ещё нет, но есть примерное — показать его
        if (last == null) {
            GpsHub.lastPrecise()?.let { last = it; consumer?.onLocationChanged(it, this) }
            GpsHub.lastApprox()?.let { approx ->
                if (last == null) { last = approx; consumer?.onLocationChanged(approx, this) }
            }
        }
        return true
    }

    private fun deliverPrecise(loc: Location) {
        last = loc
        consumer?.onLocationChanged(loc, this)
    }

    override fun stopLocationProvider() {
        job?.cancel()
        job = null
        consumer = null
    }

    override fun getLastKnownLocation(): Location? = last ?: GpsHub.lastPrecise()

    override fun destroy() {
        stopLocationProvider()
        scope.cancel()
    }
}
