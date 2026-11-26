package com.example.track.map

import android.content.Context
import androidx.preference.PreferenceManager
import com.example.track.Config
import com.example.track.data.TrackerState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.MapView

/**
 * Карта Пензы без интернета.
 *
 * Способ 0 (основной): плитки встроены в APK — app/src/main/assets/OSM-DE/{z}/{x}/{y}.png.
 * Их один раз готовит скрипт tools/make_penza_map.py. osmdroid сам читает плитки из assets
 * (MapTileAssetsProvider стоит первым в цепочке MapTileProviderBasic), ничего копировать не нужно.
 *
 * Способ 1 (из приложения): кнопка «Карта Пензы» один раз скачивает плитки
 * города (масштабы 10–16) в постоянный кэш osmdroid. Дальше карта открывается
 * без сети; на масштабах 17+ растягивается 16-й уровень.
 *
 * Способ 2 (для парка устройств): подготовить архив плиток один раз на ПК
 * (например, Mobile Atlas Creator → формат «Osmdroid SQLite», источник с именем OSM-DE)
 * и скопировать файл в Android/data/com.example.track/files/osmdroid/ на телефоне.
 * osmdroid сам подхватывает архивы из этой папки.
 */
object OfflineMap {

    val tileSource = XYTileSource(
        Config.TILE_SOURCE_NAME, 0, 19, 256, ".png",
        arrayOf(Config.TILE_SOURCE_URL)
    )

    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val savedTiles: Int = 0,
        val savedAt: Long = 0L,
        val errors: Int = 0,
        /** Карта встроена в APK (папка assets/OSM-DE не пустая). */
        val bundled: Boolean = false
    )

    val state = MutableStateFlow(State())

    private const val PREFS = "offline_map"
    private const val K_TILES = "penza_tiles"
    private const val K_AT = "penza_at"
    private const val K_ERR = "penza_errors"

    /** Вызывать в MainActivity.onCreate до создания MapView. */
    fun configure(context: Context) {
        val cfg = Configuration.getInstance()
        cfg.load(context, PreferenceManager.getDefaultSharedPreferences(context))
        // тайл-серверы режут запросы с дефолтным user-agent
        cfg.setUserAgentValue(context.packageName)
        // папка, доступная по USB: Android/data/<пакет>/files/osmdroid
        val base = File(context.getExternalFilesDir(null) ?: context.filesDir, "osmdroid")
        base.mkdirs()
        cfg.setOsmdroidBasePath(base)
        cfg.setOsmdroidTileCache(File(base, "tiles").apply { mkdirs() })
        // скачанные плитки считаем свежими год — без сети они не «протухают» и не перекачиваются
        cfg.setExpirationOverrideDuration(365L * 24 * 60 * 60 * 1000)
        // запас под город с пригородами и масштабы 10–16 (~100 МБ)
        cfg.setTileFileSystemCacheMaxBytes(1_500L * 1024 * 1024)
        cfg.setTileFileSystemCacheTrimBytes(1_200L * 1024 * 1024)

        val bundled = try {
            context.assets.list(Config.TILE_SOURCE_NAME)?.isNotEmpty() == true
        } catch (_: Exception) {
            false
        }
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        state.value = State(
            savedTiles = p.getInt(K_TILES, 0),
            savedAt = p.getLong(K_AT, 0L),
            errors = p.getInt(K_ERR, 0),
            bundled = bundled
        )
    }

    fun penzaBox() = BoundingBox(
        Config.PENZA_NORTH, Config.PENZA_EAST, Config.PENZA_SOUTH, Config.PENZA_WEST
    )

    /** Скачать плитки Пензы в кэш. Нужен интернет; занимает несколько минут. */
    fun downloadPenza(context: Context, mapView: MapView) {
        if (state.value.running) return
        val app = context.applicationContext
        val cm = try {
            CacheManager(mapView)
        } catch (e: Exception) {
            TrackerState.log("офлайн-карта: ${e.message}")
            return
        }
        val box = penzaBox()
        val total = cm.possibleTilesInArea(box, Config.OFFLINE_ZOOM_MIN, Config.OFFLINE_ZOOM_MAX)
        state.value = state.value.copy(running = true, done = 0, total = total)
        TrackerState.log("скачиваю карту Пензы: $total плиток")

        cm.downloadAreaAsyncNoUI(
            app, box, Config.OFFLINE_ZOOM_MIN, Config.OFFLINE_ZOOM_MAX,
            object : CacheManager.CacheManagerCallback {
                override fun onTaskComplete() = finish(app, total, 0)

                override fun onTaskFailed(errors: Int) = finish(app, total, errors)

                override fun updateProgress(
                    progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int
                ) {
                    state.value = state.value.copy(done = progress)
                }

                override fun downloadStarted() {}

                override fun setPossibleTilesInArea(total: Int) {
                    state.value = state.value.copy(total = total)
                }
            }
        )
    }

    private fun finish(context: Context, total: Int, errors: Int) {
        val now = System.currentTimeMillis()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(K_TILES, total - errors)
            .putLong(K_AT, now)
            .putInt(K_ERR, errors)
            .apply()
        state.value = State(
            savedTiles = total - errors, savedAt = now, errors = errors,
            bundled = state.value.bundled
        )
        TrackerState.log(
            if (errors == 0) "карта Пензы скачана: $total плиток"
            else "карта Пензы скачана с ошибками: $errors из $total — повторите при хорошей связи"
        )
    }
}
