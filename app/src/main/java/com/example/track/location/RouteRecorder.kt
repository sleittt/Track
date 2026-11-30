package com.example.track.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.example.track.Config
import com.example.track.data.Repo
import com.example.track.data.TrackerState
import com.example.track.model.Fix
import com.example.track.model.GpsState
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Запись пройденного маршрута по GPS.
 *
 * Источник позиции ОДИН на всё приложение — GpsHub (синглтон на весь процесс). Он не
 * пересоздаётся при переключении экранов или старте/конце смены, поэтому GPS не «слетает».
 * Сюда приходят уже отфильтрованные фиксы в TrackerState.currentLocation. Здесь только
 * логика записи трека: отсев шума стоянки (подтверждение движения) и дописывание в маршрут.
 *
 * Индикатор GPS (TrackerState.gps) ведёт GpsHub, поэтому этот класс его не пишет.
 */
class RouteRecorder(private val context: Context) {

    private var lastFix: Location? = null          // последний ПРИНЯТЫЙ фикс
    private var lastAcceptedElapsed = 0L           // когда он принят (монотонные часы)
    private var committed: Location? = null        // последняя точка, ушедшая в трек
    private var candidate: Location? = null        // ждёт подтверждения движения
    private var started = false
    private var lastState: GpsState? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        started = true
        committed = null
        candidate = null
        // при возобновлении смены продолжаем от последней точки маршрута
        TrackerState.route.value.lastOrNull { it.source == PointSource.GPS }?.let { p ->
            committed = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = p.lat; longitude = p.lon; time = p.timeMs
            }
        }
        job?.cancel()
        job = scope.launch {
            TrackerState.currentLocation.collect { loc ->
                if (loc != null) onFix(loc)
            }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        job?.cancel()
        job = null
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

    /** Вызывается раз в ~0.5 с из сервиса. Индикатор GPS ведёт GpsHub, тут только лог переходов. */
    fun tick() {
        val state = TrackerState.gps.value.state
        if (state != lastState) {
            when (state) {
                GpsState.OK -> TrackerState.log("GPS: координаты есть")
                GpsState.NO_FIX -> TrackerState.log("GPS: нет координат — пишем только метки")
                GpsState.OFF -> TrackerState.log("GPS выключен в настройках — пишем только метки")
            }
            lastState = state
        }
    }

    private fun onFix(loc: Location) {
        // сетевой/грубый фикс игнорируем для записи — берём точный (его уже отобрал GpsHub)
        if (!loc.hasAccuracy() || loc.accuracy > Config.GPS_MAX_ACCURACY_M) return
        lastFix = loc
        lastAcceptedElapsed = SystemClock.elapsedRealtime()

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
