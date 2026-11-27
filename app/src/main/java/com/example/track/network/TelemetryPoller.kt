package com.example.track.network

import com.example.track.Config
import com.example.track.data.TrackerState
import com.example.track.model.TelemetryStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Опрос API для экрана «Приборы».
 * Работает, только пока экран открыт (start/stop из DashboardScreen), —
 * так приложение не дёргает API, когда приборы никто не смотрит.
 * Интервал Config.TELEMETRY_POLL_MS; при выборе другой машины запрос уходит сразу.
 */
object TelemetryPoller {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** Какой источник использовать — по настройкам в Config. null — не настроено. */
    private fun source(): TelemetrySource? = when {
        Config.TELEMETRY_DEMO -> DemoTelemetrySource()
        !EraClient.isConfigured() -> null
        else -> EraTelemetrySource()
    }

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        val src = source()
        if (src == null) {
            TrackerState.telemetryStatus.value =
                TelemetryStatus(false, "API не настроено: логин/пароль в secrets.properties")
            return
        }
        job = scope.launch {
            val demo = src is DemoTelemetrySource
            val interval = if (demo) 1_000L else Config.TELEMETRY_POLL_MS
            while (isActive) {
                val vehicle = TrackerState.selectedVehicle.value
                // данные другой машины на экране не держим
                if (TrackerState.telemetry.value?.vehicleId != vehicle.uuid) {
                    TrackerState.telemetry.value = null
                    TrackerState.cabinTempC.value = null
                }

                if (!demo && !TrackerState.online.value) {
                    TrackerState.telemetryStatus.value = TelemetryStatus(false, "нет связи")
                } else {
                    try {
                        val t = src.fetch(vehicle)
                        // пока шёл запрос, могли выбрать другую машину — тогда ответ не показываем
                        if (TrackerState.selectedVehicle.value.uuid == vehicle.uuid) {
                            TrackerState.telemetry.value = t
                            // температура салона приходит только у машин с датчиком (чаще троллейбусы);
                            // если поля нет — не трогаем, останется заглушка «— °C»
                            TrackerState.cabinTempC.value = t.cabinTempC
                            TrackerState.telemetryStatus.value =
                                TelemetryStatus(true, if (demo) "ДЕМО-данные" else "АСМ ЭРА ✓")
                        }
                    } catch (e: Exception) {
                        TrackerState.telemetryStatus.value =
                            TelemetryStatus(false, "API: ${e.message ?: "ошибка"}".take(90))
                    }
                }
                // ждём интервал — или раньше, если выбрали другую машину
                withTimeoutOrNull(interval) {
                    TrackerState.selectedVehicle.first { it.uuid != vehicle.uuid }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }
}
