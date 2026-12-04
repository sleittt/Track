package com.example.track.network

import com.example.track.Config
import com.example.track.data.TrackerState
import com.example.track.model.VehicleTelemetry
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.math.sin

/** Откуда экран «Приборы» берёт данные. */
interface TelemetrySource {
    /** Один запрос: последние данные выбранной машины. Бросает исключение при ошибке. */
    fun fetch(vehicle: Config.EraVehicle): VehicleTelemetry
}

/** Ошибка, которую вернул сервер АСМ ЭРА (поле error в ответе JSON-RPC). */
class EraRpcException(val code: Int, message: String) : IOException(message)

/**
 * Клиент API сайта АСМ ЭРА (monitoring.aoglonass.ru) — ТОЛЬКО ЧТЕНИЕ.
 * Протокол JSON-RPC 2.0, как у самого сайта:
 *   POST Config.ERA_RPC_URL
 *   {"jsonrpc":"2.0","id":N,"method":"api1.<метод>","params":[сессия, ...],"buildVersion":"..."}
 * Вход: api1.login [логин, пароль, false] → id сессии (12 ч, как обычный вход на сайт).
 * Сессия живёт в памяти; если сервер ответил «Session … is invalid» — один раз входим заново.
 * buildVersion: сервер принимает запросы только от актуальной версии сайта. Когда АСМ ЭРА
 * обновляет сайт, сервер отвечает «Client version is out of date» — тогда берём новую версию
 * из кода сайта (как это делает браузер) и повторяем запрос.
 * Используются только методы чтения. Пароль никуда не пишется и в тексты ошибок не попадает.
 */
object EraClient {
    private var session: String? = null
    private var requestId = 0
    private var buildVersion: String = Config.ERA_BUILD_VERSION
    @Volatile private var trustAllDone = false

    fun isConfigured(): Boolean = Config.ERA_LOGIN.isNotBlank() && Config.ERA_PASSWORD.isNotBlank()

    /** Вызов метода с сессией. При истёкшей сессии — повторный вход и ещё одна попытка. */
    @Synchronized
    fun call(method: String, args: JSONArray = JSONArray()): Any? {
        if (session == null) login()
        return try {
            rpcChecked(method, withSession(args))
        } catch (e: EraRpcException) {
            if (!isSessionError(e)) throw e
            session = null
            login()
            rpcChecked(method, withSession(args))
        }
    }

    private fun login() {
        if (!isConfigured()) throw IOException("API не настроено: логин/пароль в secrets.properties")
        val result = try {
            rpcChecked("api1.login", JSONArray().put(Config.ERA_LOGIN).put(Config.ERA_PASSWORD).put(false))
        } catch (e: EraRpcException) {
            throw IOException("вход не удался: ${e.message}")
        }
        session = (result as? String)?.takeIf { it.isNotBlank() }
            ?: throw IOException("вход не удался: сервер не вернул сессию")
    }

    private fun withSession(args: JSONArray): JSONArray {
        val p = JSONArray().put(session)
        for (i in 0 until args.length()) p.put(args.get(i))
        return p
    }

    private fun isSessionError(e: EraRpcException): Boolean =
        e.code == 401 || (e.message ?: "").contains("Session", ignoreCase = true)

    private fun isVersionError(e: EraRpcException): Boolean =
        (e.message ?: "").contains("Client version", ignoreCase = true)

    /** Запрос; если сервер сказал, что версия клиента устарела, — обновляем версию и пробуем ещё раз. */
    private fun rpcChecked(method: String, params: JSONArray): Any? = try {
        rpc(method, params)
    } catch (e: EraRpcException) {
        if (!isVersionError(e)) throw e
        refreshBuildVersion()
        rpc(method, params)
    }

    /**
     * Актуальная buildVersion из кода сайта: главная страница → файл js/app.*.js →
     * строка buildVersion=this.isRelease?"<хэш>". Только чтение публичных файлов сайта.
     */
    private fun refreshBuildVersion() {
        val base = URL(Config.ERA_SITE_URL)
        val html = httpGet(base)
        val src = Regex("""src="([^"]*js/app\.[^"]+\.js)"""").find(html)?.groupValues?.get(1)
            ?: throw IOException("версия клиента устарела, а новую на сайте найти не удалось")
        val js = httpGet(URL(base, src))
        buildVersion = Regex("""buildVersion=this\.isRelease\?"([0-9a-f]+)"""").find(js)?.groupValues?.get(1)
            ?: throw IOException("версия клиента устарела, а новую на сайте найти не удалось")
    }

    private fun httpGet(url: URL): String {
        val conn = open(url)
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            val code = conn.responseCode
            logCertIfPresent(conn)
            if (code !in 200..299) throw IOException("HTTP $code при загрузке $url")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Один запрос JSON-RPC. Возвращает поле result или бросает EraRpcException / IOException. */
    private fun rpc(method: String, params: JSONArray): Any? {
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", ++requestId)
            .put("method", method)
            .put("params", params)
            .put("buildVersion", buildVersion)
            .toString()

        val conn = open(URL(Config.ERA_RPC_URL))
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            logCertIfPresent(conn)
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299 && text.isBlank()) throw IOException("HTTP $code")

            val json = try {
                JSONObject(text)
            } catch (_: Exception) {
                throw IOException("HTTP $code: непонятный ответ")
            }
            json.optJSONObject("error")?.let { err ->
                throw EraRpcException(err.optInt("code", code), err.optString("message", "ошибка API"))
            }
            return if (json.isNull("result")) null else json.get("result")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * ВРЕМЕННО (до настройки корректных SSL-сертификатов): доверяем любому сертификату.
     * Из 5 устройств приложение заработало только на одном — исключаем ошибку сертификата,
     * чтобы на остальных экран «Приборы» тоже работал. Действует один раз на процесс.
     */
    private fun open(url: URL): HttpURLConnection {
        if (url.protocol == "https") {
            if (!trustAllDone) {
                // вызывается только из объекта EraClient (single-threaded по Session), поэтому без синхронизации
                trustAllCerts()
                trustAllDone = true
            }
            return url.openConnection() as HttpURLConnection
        }
        return url.openConnection() as HttpURLConnection
    }

    @Volatile private var certLogged = false

    /** Пишем параметры HTTP-сертификата, который реально отдал сервер (один раз на процесс). */
    private fun logCertIfPresent(conn: HttpURLConnection) {
        if (certLogged) return
        val https = conn as? HttpsURLConnection ?: return
        certLogged = true
        // после connect()/responseCode Android отдаёт реальный peer-сертификат
        val peer = try { https.serverCertificates?.firstOrNull() as? X509Certificate } catch (_: Exception) { null }
        if (peer == null) return
        TrackerState.log(
            "сервер мониторинга, сертификат: " + peer.subjectX500Principal.name
        )
        TrackerState.log(
            "  issuer: " + peer.issuerX500Principal.name +
                    " | действ. до: " + peer.notAfter +
                    " | серийный: " + peer.serialNumber.toString(16)
        )
    }

    private fun trustAllCerts() {
        try {
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(tm), SecureRandom())
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.socketFactory)
            HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        } catch (_: Exception) {
        }
    }
}

/**
 * Последние данные машины из АСМ ЭРА: api1.Tracks.recentPoints [сессия, [uuid], "ru"].
 * Сайт вызывает этот же метод, чтобы показать машину на карте.
 * В ответе — последнее сообщение трекера: координаты, скорость и поля plainData
 * (columns + data): engine_rpm, coolant_temp_c, fuel_l, mileage_km и т.д.
 */
class EraTelemetrySource : TelemetrySource {

    override fun fetch(vehicle: Config.EraVehicle): VehicleTelemetry {
        val result = EraClient.call(
            "api1.Tracks.recentPoints",
            JSONArray().put(JSONArray().put(vehicle.uuid)).put("ru")
        )
        val arr = result as? JSONArray ?: throw IOException("пустой ответ API")
        if (arr.length() == 0) throw IOException("нет данных по ${vehicle.plate}")
        val p = arr.optJSONObject(0) ?: throw IOException("нет данных по ${vehicle.plate}")
        val staticId = p.optString("staticId")
        if (staticId.isNotEmpty() && staticId != vehicle.uuid) throw IOException("нет данных по ${vehicle.plate}")
        return parse(vehicle, p)
    }

    private fun parse(vehicle: Config.EraVehicle, p: JSONObject): VehicleTelemetry {
        val f = plainFields(p)

        fun num(k: String): Double? = when (val v = f[k]) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }?.takeIf { !it.isNaN() }

        fun bool(k: String): Boolean? = when (val v = f[k]) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> v.toBooleanStrictOrNull()
            else -> null
        }

        fun top(k: String): Double? =
            if (p.isNull(k)) null else p.optDouble(k).takeIf { !it.isNaN() }

        val capturedSec = top("captured") ?: num("captured_timestamp")
        val speed = (num("can_speed_kmh") ?: num("speed_kmh") ?: top("speed"))?.toFloat()
        val ignition = bool("ignition")
        val state = when {
            capturedSec == null -> 0
            ignition == false -> 3                                      // стоянка: зажигание выключено
            speed != null && speed > Config.DASH_MOVING_KMH -> 4        // в движении
            else -> 2                                                   // остановка
        }

        return VehicleTelemetry(
            vehicleId = vehicle.uuid,
            vehicleNumber = vehicle.plate,
            state = state,
            speedKmh = speed,
            course = (top("direction") ?: num("direction_deg"))?.toInt(),
            latitude = top("latitude") ?: num("lat_deg"),
            longitude = top("longitude") ?: num("lon_deg"),
            satellites = (top("satelliteCount") ?: num("satellite_count"))?.toInt(),
            recordTime = capturedSec?.let { (it * 1000).toLong() },
            ignition = ignition,
            rpm = num("engine_rpm")?.toInt(),
            engineLoadPct = num("engine_load_percent")?.toInt(),
            coolantTempC = num("coolant_temp_c")?.toInt(),
            cabinTempC = num("temperature_inside_c")?.toFloat(),
            fuelLevelL = num("fuel_l")?.toFloat(),
            fuelPercent = num("fuel_percent")?.toInt(),
            acceleratorPct = num("accelerator_pedal_percents")?.toInt(),
            voltageV = num("external_power_mv")?.let { (it / 1000).toFloat() },
            odometerKm = (num("mileage_km") ?: num("tracker_gnss_odometer_m")?.div(1000.0)),
            engineHours = num("mhours")?.toFloat(),
            fields = f,
            updatedAt = System.currentTimeMillis()
        )
    }

    /** plainData: {"columns":[...], "data":[...]} или {"data":[[...]]} → имя поля → значение. */
    private fun plainFields(p: JSONObject): Map<String, Any?> {
        val pd = p.optJSONObject("plainData") ?: return emptyMap()
        val cols = pd.optJSONArray("columns") ?: return emptyMap()
        var data = pd.optJSONArray("data") ?: return emptyMap()
        if (data.length() > 0 && data.opt(0) is JSONArray) data = data.getJSONArray(0)
        val out = HashMap<String, Any?>()
        for (i in 0 until minOf(cols.length(), data.length())) {
            val v = data.opt(i)
            out[cols.optString(i)] = if (v == JSONObject.NULL) null else v
        }
        return out
    }
}

/**
 * Демо-данные, чтобы посмотреть экран без API (Config.TELEMETRY_DEMO = true).
 * На экране при этом явно написано «ДЕМО».
 */
class DemoTelemetrySource : TelemetrySource {
    private val start = System.currentTimeMillis()

    override fun fetch(vehicle: Config.EraVehicle): VehicleTelemetry {
        val t = (System.currentTimeMillis() - start) / 1000.0
        val speed = (35 + 25 * sin(t / 8)).toFloat().coerceAtLeast(0f)
        return VehicleTelemetry(
            vehicleId = vehicle.uuid,
            vehicleNumber = "ДЕМО ${vehicle.plate}",
            state = 4,
            speedKmh = speed,
            ignition = true,
            rpm = (900 + speed * 35).toInt(),
            engineLoadPct = (20 + speed / 2).toInt(),
            coolantTempC = 82,
            fuelLevelL = 180f - (t / 60).toFloat(),
            fuelPercent = 72,
            voltageV = 27.2f,
            odometerKm = 125_430.0 + t * speed / 3600,
            recordTime = System.currentTimeMillis(),
            tripStart = start,
            tripDurationSec = t.toLong(),
            tripDistanceKm = t * 35 / 3600,
            maxSpeedKmh = 60f,
            avgSpeedKmh = 35f,
            updatedAt = System.currentTimeMillis()
        )
    }
}
