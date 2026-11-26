package com.example.track.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.track.Config
import com.example.track.data.Repo
import com.example.track.data.TrackerState
import com.example.track.model.PassRecord
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Индикатор связи + отправка проходов на сервер.
 *  - Связь = есть сеть с подтверждённым интернетом (NET_CAPABILITY_VALIDATED).
 *    Wi-Fi без интернета или с неавторизованным порталом считается «нет связи».
 *  - Закрытый проход сразу пишется в очередь на диске (Repo), без связи просто копится.
 *  - Как только связь появилась — очередь уходит пачками; после ошибок — пауза растёт до 5 мин.
 * Формат запроса тот же, что в BeaconTracker: POST JSON-массив, ключи = колонки beacon_sessions.
 * На сервере его принимает Java-приёмник BeaconServer (/opt/beacon-api, порт 8000 за Apache-прокси /api/):
 * проверяет обязательные поля id, mac, name, entry_time, peak_rssi_dbm, peak_time, exit_time,
 * пишет в PostgreSQL с ON CONFLICT (id) DO UPDATE (повторная отправка не плодит дубли)
 * и отвечает {"status":"ok","inserted":N}.
 */
object Uploader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var started = false

    fun start(context: Context) {
        synchronized(this) {
            if (started) return
            started = true
        }
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        TrackerState.online.value = isOnline(cm.getNetworkCapabilities(cm.activeNetwork))
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                setOnline(isOnline(caps))
            }

            override fun onLost(network: Network) {
                setOnline(false)
            }
        })
        scope.launch { loop() }
    }

    /** Попробовать отправить сейчас (новый проход или кнопка). */
    fun syncNow() {
        trigger.trySend(Unit)
    }

    private fun isOnline(caps: NetworkCapabilities?): Boolean =
        caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private fun setOnline(v: Boolean) {
        val was = TrackerState.online.value
        TrackerState.online.value = v
        if (v && !was) {
            TrackerState.log("связь появилась")
            trigger.trySend(Unit)
        } else if (!v && was) {
            TrackerState.log("связь пропала — проходы копятся в очереди")
        }
    }

    private suspend fun loop() {
        var wait = Config.UPLOAD_INTERVAL_MS
        while (true) {
            withTimeoutOrNull(wait) { trigger.receive() }
            if (!TrackerState.online.value) continue
            val batch = Repo.unsent(Config.UPLOAD_BATCH)
            if (batch.isEmpty()) {
                wait = Config.UPLOAD_INTERVAL_MS
                continue
            }
            val result = post(buildJson(batch))
            val time = TrackerState.shortTime(System.currentTimeMillis())
            if (result.isSuccess) {
                Repo.markSent(batch.map { it.id }.toSet())
                TrackerState.lastSync.value = "$time отправлено ${batch.size}"
                // если в очереди осталось ещё — следующая пачка сразу
                wait = if (TrackerState.pendingCount.value > 0) 1_000L else Config.UPLOAD_INTERVAL_MS
            } else {
                val err = result.exceptionOrNull()?.message ?: "ошибка"
                TrackerState.lastSync.value = "$time сервер: ${err.take(80)}"
                TrackerState.log("отправка не удалась: ${err.take(120)}")
                wait = (wait * 2).coerceIn(Config.UPLOAD_INTERVAL_MS, Config.UPLOAD_MAX_BACKOFF_MS)
            }
        }
    }

    /**
     * JSON для сервера: ключи совпадают с колонками beacon_sessions (как в BeaconTracker).
     * Поля с null не передаются — так же вёл себя Gson в старом приложении.
     */
    fun buildJson(list: List<PassRecord>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val arr = JSONArray()
        list.forEach { r ->
            val o = JSONObject()
            o.put("id", r.id)
            o.put("mac", r.mac)
            o.put("name", r.serverName)
            o.put("entry_time", fmt.format(Date(r.entryTime)))
            o.put("peak_rssi_dbm", r.peakRssi)
            o.put("peak_time", fmt.format(Date(r.peakTime)))
            o.put("exit_time", fmt.format(Date(r.exitTime)))
            r.entryLat?.let { o.put("entry_lat", it) }
            r.entryLon?.let { o.put("entry_lon", it) }
            r.peakLat?.let { o.put("peak_lat", it) }
            r.peakLon?.let { o.put("peak_lon", it) }
            r.exitLat?.let { o.put("exit_lat", it) }
            r.exitLon?.let { o.put("exit_lon", it) }
            arr.put(o)
        }
        return arr.toString()
    }

    private fun isReceiverOk(body: String): Boolean = try {
        JSONObject(body).optString("status") == "ok"
    } catch (_: Exception) {
        false
    }

    private fun post(json: String): Result<String> =
        try {
            val conn = URL(Config.API_URL).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            when {
                code !in 200..299 -> Result.failure(IOException("HTTP $code: ${body.take(80)}"))
                // Важно: если приёмник (Java BeaconServer) не отвечает или путь неверный,
                // Apache на сервере отдаёт свою HTML-заглушку тоже с кодом 200.
                // Поэтому успехом считаем только JSON приёмника {"status":"ok","inserted":N},
                // иначе проходы пометились бы «на сервере», хотя в базу ничего не попало.
                isReceiverOk(body) -> Result.success(body)
                else -> Result.failure(
                    IOException("ответил не приёмник: ${body.take(60).replace("\n", " ")}")
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
}
