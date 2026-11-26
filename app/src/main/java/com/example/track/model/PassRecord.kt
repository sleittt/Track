package com.example.track.model

/**
 * Один проход мимо метки (бывшая «сессия» BeaconTracker).
 * Координаты null, если в тот момент GPS не работал.
 */
data class PassRecord(
    val id: Long,
    val minor: Int,
    val mac: String,
    val deviceName: String?,
    val entryTime: Long,
    val peakRssi: Int,
    val peakTime: Long,
    val exitTime: Long,
    val entryLat: Double?, val entryLon: Double?,
    val peakLat: Double?, val peakLon: Double?,
    val exitLat: Double?, val exitLon: Double?,
    /** true — хотя бы одна точка прохода имеет GPS-координаты. */
    val gpsOk: Boolean,
    val sent: Boolean = false
) {
    /** Значение поля name для сервера: номер метки + имя устройства, если оно вещается. */
    val serverName: String
        get() = "Minor $minor" + (deviceName?.let { " / $it" } ?: "")
}

/** Открытая зона: метку сейчас слышно (или не слышно меньше EXIT_TIMEOUT_MS). */
data class ActivePass(
    val minor: Int,
    val entryTime: Long,
    val peakRssi: Int,
    val lastRssi: Int,
    val lastSeen: Long,
    /** Сигнал пропал больше SIGNAL_LOST_MS назад, но проход ещё не закрыт — ждём возврата. */
    val signalLost: Boolean,
    val lat: Double?,
    val lon: Double?
)

data class NearbyBeacon(val minor: Int, val mac: String, val rssi: Int, val lastSeen: Long)

/** Метка на загруженном пути: где и когда проехали метку с этим номером. */
data class PassMark(val minor: Int, val timeMs: Long, val lat: Double, val lon: Double)
