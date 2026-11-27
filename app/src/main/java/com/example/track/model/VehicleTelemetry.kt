package com.example.track.model

/**
 * Данные машины для экрана «Приборы». Берутся ТОЛЬКО из API АСМ ЭРА
 * (Tracks.recentPoints — последнее сообщение с трекера машины).
 * Наше приложение (GPS телефона) сюда ничего не пишет.
 * null в поле — показателя в сообщении нет (не у всех машин подключены все датчики).
 */
data class VehicleTelemetry(
    /** uuid машины в АСМ ЭРА. */
    val vehicleId: String? = null,
    /** Госномер. */
    val vehicleNumber: String? = null,
    /** Состояние: 0 нет данных, 1 отключена, 2 остановка, 3 стоянка, 4 в движении. */
    val state: Int? = null,
    /** Скорость, км/ч: по CAN машины, если есть, иначе по GPS трекера. */
    val speedKmh: Float? = null,
    val course: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val satellites: Int? = null,
    /** Когда сообщение сформировано на борту (мс). */
    val recordTime: Long? = null,

    // --- CAN / OBD машины (поля сообщения трекера) ---
    val ignition: Boolean? = null,
    val rpm: Int? = null,
    val engineLoadPct: Int? = null,
    val coolantTempC: Int? = null,
    /** Температура внутри транспорта (салон), °C. Есть только у машин с датчиком (чаще троллейбусы). */
    val cabinTempC: Float? = null,
    val fuelLevelL: Float? = null,
    val fuelPercent: Int? = null,
    val acceleratorPct: Int? = null,
    /** Бортовое напряжение, В. */
    val voltageV: Float? = null,
    /** Пробег машины, км. Сначала одометр по CAN, иначе одометр трекера GNSS. */
    val odometerKm: Double? = null,
    /** Наработка двигателя, ч (моточасы), если приходит. */
    val engineHours: Float? = null,
    /** Все поля сообщения как пришли из API — для отладки. */
    val fields: Map<String, Any?> = emptyMap(),

    // --- данные поездки: заготовка, метод API для них ещё не подключён ---
    val tripStart: Long? = null,
    val tripDurationSec: Long? = null,
    val tripDistanceKm: Double? = null,
    val maxSpeedKmh: Float? = null,
    val avgSpeedKmh: Float? = null,

    /** Когда приложение получило ответ (мс). */
    val updatedAt: Long = 0L
)

/** Состояние связи экрана «Приборы» с API. */
data class TelemetryStatus(
    val ok: Boolean = false,
    val text: String = "API не настроено"
)
