package com.example.track.data

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import kotlin.collections.plusAssign

class TrackRecorderService : Service() {

    private lateinit var locationManager: LocationManager
    private var lastGpsFixTime = 0L
    private var lastFix: Location? = null   // последний ПРИНЯТЫЙ фикс — единая точка отсчёта

    private val listener = LocationListener { loc ->

        if (loc.provider == LocationManager.GPS_PROVIDER) lastGpsFixTime = loc.time
        if (loc.provider == LocationManager.NETWORK_PROVIDER &&
            loc.time - lastGpsFixTime < 5000) return@LocationListener

        if (loc.accuracy > 25f) return@LocationListener

        val prev = lastFix
        val r = FloatArray(1)
        if (prev != null) {
            Location.distanceBetween(prev.latitude, prev.longitude, loc.latitude, loc.longitude, r)
        }
        val dist = if (prev != null) r[0] else 0f
        val dtMs = if (prev != null) (loc.time - prev.time).coerceAtLeast(1) else 1
        val speedMs = dist / dtMs * 1000f

        // ТЕЛЕПОРТ: >150 м и быстрее 40 м/с (144 км/ч)
        val teleport = prev != null && dist > 150f && speedMs > 40f

        // СКАЧОК ВЫШКИ: сетевой фикс, прыгнувший дальше 40 м от принятого положения
        val networkJump = prev != null &&
                loc.provider == LocationManager.NETWORK_PROVIDER && dist > 40f

        if (teleport || networkJump) return@LocationListener

        lastFix = loc
        TrackStore.currentLocation.value = loc

        if (TrackStore.status.value == TrackStat.RECORDING) {
            val c = TrackStore.committedLoc
            if (c == null) {                       // первая точка трека
                TrackStore.commitPoint(loc)
                return@LocationListener
            }
            val cand = TrackStore.candidateLoc
            if (cand == null) {                    // кандидата нет — решаем, движение ли это
                val r = FloatArray(1)
                Location.distanceBetween(c.latitude, c.longitude, loc.latitude, loc.longitude, r)
                if (r[0] >= 2.5f) TrackStore.candidateLoc = loc   // сдвинулись >2.5 м — запоминаем
                return@LocationListener                            // иначе шум стоянки, игнор
            }
            val rBack = FloatArray(1)
            Location.distanceBetween(c.latitude, c.longitude, loc.latitude, loc.longitude, rBack)
            if (rBack[0] < 10f) {
                TrackStore.candidateLoc = null    // вернулись к подтверждённой — кандидат была вспышкой
            } else {
                TrackStore.commitPoint(cand)      // движение подтвердилось — кандидат в трек
                TrackStore.candidateLoc = loc
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        val channel = NotificationChannel(
            "track", "Запись трека", NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif: Notification = NotificationCompat.Builder(this, "track")
            .setContentTitle("TrackMe")
            .setContentText("Идёт запись трека...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(1, notif)
        }

        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            TrackStore.gpsError.value = "GPS выключен. Включите геолокацию в настройках."
            stopForeground(STOP_FOREGROUND_REMOVE)  // убрать уведомление
            stopSelf()
            return START_NOT_STICKY
        }

        locationManager.requestLocationUpdates(
            LocationManager.GPS_PROVIDER, 2000L, 1f, listener, Looper.getMainLooper()
        )
        locationManager.requestLocationUpdates(
            LocationManager.NETWORK_PROVIDER, 2000L, 1f, listener, Looper.getMainLooper()
        )
        return START_STICKY
    }

    override fun onDestroy() {
        locationManager.removeUpdates(listener)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}