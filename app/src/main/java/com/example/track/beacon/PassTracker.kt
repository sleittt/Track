package com.example.track.beacon

import com.example.track.Config
import com.example.track.data.TrackerState
import com.example.track.model.ActivePass
import com.example.track.model.Fix
import com.example.track.model.PassRecord

/**
 * Отбив меток: вход / пик / выход по каждой метке (ключ — Minor, а не MAC,
 * чтобы смена MAC у метки не рвала проход).
 *
 * Антидребезг выхода. Слабый сигнал на остановке «мигает»: пакеты то есть, то нет,
 * и раньше это давало несколько входов-выходов в секунду. Теперь:
 *  1. каждый принятый пакет запоминает момент и координаты — это кандидат в точку выхода;
 *  2. метку не слышно SIGNAL_LOST_MS (3 с) — «сигнал пропал»: точка выхода запомнена,
 *     но сессия НЕ закрыта. Сигнал вернулся (обычно через ~5 с) — продолжаем ту же сессию;
 *  3. проход закрывается, только если метку не слышно EXIT_TIMEOUT_MS (12 с) подряд;
 *  4. после таймаута проход «ставится» (сохраняется, уходит в очередь на сервер)
 *     с временем и координатами выхода = последний пакет, а не момент таймаута.
 *
 * Все методы вызываются на главном потоке сервиса.
 */
class PassTracker(
    private val fixProvider: () -> Fix?,
    private val onClosed: (PassRecord) -> Unit
) {
    private class Zone(
        val minor: Int,
        var mac: String,
        var name: String?,
        val entryTime: Long,
        val entryFix: Fix?
    ) {
        var peakRssi = Int.MIN_VALUE
        var peakTime = 0L
        var peakFix: Fix? = null
        var lastSeen = 0L
        var lastSeenFix: Fix? = null
        var lastRssi = 0
        var lostLogged = false
    }

    private val zones = HashMap<Int, Zone>()

    fun onPacket(minor: Int, mac: String, name: String?, rssi: Int, now: Long = System.currentTimeMillis()) {
        if (rssi < Config.MIN_RSSI) return
        val fix = fixProvider()
        val z = zones.getOrPut(minor) {
            TrackerState.log("вход в зону метки $minor ($rssi dBm)")
            Zone(minor, mac, name, now, fix)
        }
        z.mac = mac
        if (name != null) z.name = name
        if (rssi > z.peakRssi) {
            z.peakRssi = rssi
            z.peakTime = now
            z.peakFix = fix
        }
        if (z.lostLogged) {
            TrackerState.log("метка $minor: сигнал вернулся через ${(now - z.lastSeen) / 1000} с — та же сессия")
            z.lostLogged = false
        }
        z.lastSeen = now
        z.lastSeenFix = fix
        z.lastRssi = rssi
        publish()
    }

    /** Раз в ~0.5 с: закрываем зоны, где метку не слышно дольше таймаута. */
    fun tick(now: Long = System.currentTimeMillis()) {
        zones.values.forEach { z ->
            if (!z.lostLogged && now - z.lastSeen >= Config.SIGNAL_LOST_MS) {
                z.lostLogged = true
                TrackerState.log("метка ${z.minor}: сигнал пропал, ждём до ${Config.EXIT_TIMEOUT_MS / 1000} с")
            }
        }
        val closed = zones.values.filter { now - it.lastSeen >= Config.EXIT_TIMEOUT_MS }
        if (closed.isEmpty()) {
            publish(now)   // обновить «сигнал пропал» на экране (без изменений — без перерисовки)
            return
        }
        closed.forEach {
            zones.remove(it.minor)
            TrackerState.log("выход из зоны метки ${it.minor} в ${TrackerState.shortTime(it.lastSeen)}")
            onClosed(it.toRecord())
        }
        publish(now)
    }

    /** Остановка смены: закрыть все открытые зоны по последнему пакету. */
    fun closeAll() {
        zones.values.toList().forEach { onClosed(it.toRecord()) }
        zones.clear()
        publish()
    }

    private fun Zone.toRecord(): PassRecord {
        val gpsOk = entryFix != null || peakFix != null || lastSeenFix != null
        return PassRecord(
            // детерминированный id: повторная отправка того же прохода даёт тот же id
            id = entryTime * 1000 + minor % 1000,
            minor = minor,
            mac = mac,
            deviceName = name,
            entryTime = entryTime,
            peakRssi = peakRssi,
            peakTime = peakTime,
            exitTime = lastSeen,
            entryLat = entryFix?.lat, entryLon = entryFix?.lon,
            peakLat = peakFix?.lat, peakLon = peakFix?.lon,
            exitLat = lastSeenFix?.lat, exitLon = lastSeenFix?.lon,
            gpsOk = gpsOk
        )
    }

    private fun publish(now: Long = System.currentTimeMillis()) {
        TrackerState.activePasses.value = zones.values.associate { z ->
            val f = z.peakFix ?: z.entryFix
            z.minor to ActivePass(
                minor = z.minor,
                entryTime = z.entryTime,
                peakRssi = z.peakRssi,
                lastRssi = z.lastRssi,
                lastSeen = z.lastSeen,
                signalLost = now - z.lastSeen >= Config.SIGNAL_LOST_MS,
                lat = f?.lat,
                lon = f?.lon
            )
        }
    }
}
