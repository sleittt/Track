package com.example.track.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.track.Config
import com.example.track.MainActivity
import com.example.track.beacon.BleScanner
import com.example.track.beacon.PassTracker
import com.example.track.data.Repo
import com.example.track.data.TrackerState
import com.example.track.location.GpsHub
import com.example.track.location.RouteRecorder
import com.example.track.model.NearbyBeacon
import com.example.track.model.PassRecord
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint
import com.example.track.network.Uploader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Один foreground-сервис на смену: параллельно пишет GPS-маршрут и отбивает BLE-метки.
 * Если GPS отказал — маршрут продолжается по позициям меток (пунктир на карте),
 * проходы сохраняются без координат. Проходы копятся в очереди и уходят на сервер
 * через Uploader, как только есть связь.
 */
class TrackerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var recorder: RouteRecorder
    private lateinit var scanner: BleScanner
    private lateinit var passes: PassTracker
    private var wakeLock: PowerManager.WakeLock? = null
    private var running = false

    private val nearby = HashMap<Int, NearbyBeacon>()
    private var packetCounter = 0L

    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Uploader.start(this)
        recorder = RouteRecorder(this)
        passes = PassTracker(
            fixProvider = { recorder.currentFix() },
            onClosed = ::onPassClosed
        )
        scanner = BleScanner(
            this,
            onBeacon = { minor, mac, name, rssi ->
                val now = System.currentTimeMillis()
                nearby[minor] = NearbyBeacon(minor, mac, rssi, now)
                passes.onPacket(minor, mac, name, rssi, now)
            },
            onAnyPacket = { packetCounter++ },
            onError = { TrackerState.log(it) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopShift()
                return START_NOT_STICKY
            }
            ACTION_START -> startShift(newShift = true)
            else -> {
                // перезапуск системой (intent == null) или из MainActivity: продолжаем смену
                if (Repo.isShiftActive()) startShift(newShift = false)
                else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    private fun startShift(newShift: Boolean) {
        if (running) return
        if (!startAsForeground()) {
            stopSelf()
            return
        }
        running = true
        if (newShift) Repo.startNewShift(System.currentTimeMillis())
        Repo.setShiftActive(true)
        TrackerState.log(if (newShift) "смена начата" else "смена продолжена")

        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "track:shift")
            .apply { setReferenceCounted(false); acquire(14 * 60 * 60 * 1000L) }

        recorder.start()
        // единый GPS-источник: в фоне (сервис без Activity) тоже должен получать координаты
        GpsHub.ensure(this)
        if (!scanner.start()) TrackerState.log("BLE-скан не запущен (Bluetooth выключен?)")

        // быстрый тик: таймауты выхода из зон + индикатор GPS
        scope.launch {
            while (isActive) {
                passes.tick()
                recorder.tick()
                delay(500)
            }
        }
        // раз в секунду: список меток рядом, счётчик пакетов, состояние BLE
        scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                nearby.values.removeAll { now - it.lastSeen > Config.NEARBY_TTL_MS }
                TrackerState.nearby.value = HashMap(nearby)
                TrackerState.blePackets.value = packetCounter
                val btOn = scanner.isBluetoothOn()
                if (!btOn && scanner.isScanning) scanner.stop()
                if (btOn && !scanner.isScanning) scanner.start()
                TrackerState.bleOn.value = btOn && scanner.isScanning
                delay(1000)
            }
        }
        // перезапуск скана: на части прошивок фильтр «залипает»
        scope.launch {
            while (isActive) {
                delay(Config.SCAN_RESTART_MS)
                if (scanner.isScanning) {
                    scanner.stop()
                    scanner.start()
                }
            }
        }
    }

    private fun onPassClosed(r: PassRecord) {
        Repo.addPass(r)
        Uploader.syncNow()
        // GPS не было — ставим точку маршрута в известную позицию метки
        if (!r.gpsOk && running) {
            Repo.beaconPosition(r.minor)?.let { (lat, lon) ->
                Repo.appendPoint(TrackPoint(r.peakTime, lat, lon, PointSource.BEACON))
            }
        }
    }

    private fun stopShift() {
        if (running) {
            passes.closeAll()
            recorder.flushCandidate()
            shutdownWork()
        }
        Repo.setShiftActive(false)
        TrackerState.log("смена завершена")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun shutdownWork() {
        running = false
        scope.coroutineContext.cancelChildren()
        recorder.stop()
        scanner.stop()
        nearby.clear()
        TrackerState.nearby.value = emptyMap()
        TrackerState.bleOn.value = false
        TrackerState.activePasses.value = emptyMap()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        if (running) {
            // система убила сервис посреди смены: открытые зоны закрываем по последнему пакету,
            // флаг смены не снимаем — после перезапуска продолжим
            passes.closeAll()
            shutdownWork()
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Смена", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Трекер троллейбуса")
            .setContentText("Идёт запись маршрута и отбив меток")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        return try {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            true
        } catch (e: Exception) {
            // нет разрешения на геолокацию или запуск из фона запрещён
            TrackerState.log("не удалось запустить сервис: ${e.message}")
            false
        }
    }

    companion object {
        const val ACTION_START = "com.example.track.START"
        const val ACTION_STOP = "com.example.track.STOP"
        const val ACTION_RESUME = "com.example.track.RESUME"
        private const val NOTIF_ID = 1
        private const val CHANNEL_ID = "shift"
    }
}
