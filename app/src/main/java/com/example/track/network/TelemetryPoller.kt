package com.example.track.network

import com.example.track.Config
import com.example.track.data.Repo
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
 * Опрос API АСМ ЭРА, работает всё время, пока приложение живо (стартует в MainActivity).
 *  - Показатели «Приборов» — по машине, выбранной на этом экране (TrackerState.selectedVehicle).
 *  - Температура на карте — по машине ВВЕДЁННОГО при входе борта (TrackerState.boardVehicle),
 *    независимо от выбранной в «Приборах» машины.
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
                // --- показатели «Приборов»: машина, выбранная на этом экране ---
                val v = TrackerState.selectedVehicle.value
                if (TrackerState.telemetry.value?.vehicleId != v.uuid) {
                    TrackerState.telemetry.value = null
                }
                if (!demo && !TrackerState.online.value) {
                    TrackerState.telemetryStatus.value = TelemetryStatus(false, "нет связи")
                } else {
                    try {
                        val t = src.fetch(v)
                        // пока шёл запрос, могли выбрать другую машину — тогда ответ не показываем
                        if (TrackerState.selectedVehicle.value.uuid == v.uuid) {
                            TrackerState.telemetry.value = t
                            TrackerState.telemetryStatus.value =
                                TelemetryStatus(true, if (demo) "ДЕМО-данные" else "АСМ ЭРА ✓")
                        }
                    } catch (e: Exception) {
                        TrackerState.telemetryStatus.value =
                            TelemetryStatus(false, "API: ${e.message ?: "ошибка"}".take(90))
                    }
                }

                // --- температура на КАРТЕ: машина по ВВЕДЁННОМУ борту (независимо от выбора) ---
                val bv = TrackerState.boardVehicle.value
                if (bv != null) {
                    try {
                        val tb = src.fetch(bv)
                        if (TrackerState.boardVehicle.value?.uuid == bv.uuid) {
                            TrackerState.cabinTempC.value = tb.cabinTempC
                            // суточный отчёт макс/мин температуры салона
                            tb.cabinTempC?.let { Repo.noteCabinTemp(it) }
                        }
                    } catch (_: Exception) {
                        // температура борта недоступна — оставляем прошлое значение/заглушку
                    }
                } else {
                    TrackerState.cabinTempC.value = null
                }

                // ждём интервал — или раньше, если выбрали другую машину в «Приборах»
                withTimeoutOrNull(interval) {
                    TrackerState.selectedVehicle.first { it.uuid != v.uuid }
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
