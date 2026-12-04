package com.example.track.ui

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.track.Config
import com.example.track.data.TrackerState
import com.example.track.location.OutlierFilter
import com.example.track.data.Repo
import com.example.track.model.PassMark
import com.example.track.model.PassRecord
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint
import com.example.track.network.Uploader
import com.example.track.service.TrackerService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val message = MutableStateFlow<String?>(null)
    /** Живёт в TrackerState, чтобы не пропадать при закрытии экрана во время смены. */
    val importedPoints = TrackerState.imported
    val importedMarks = TrackerState.importedMarks

    private val app get() = getApplication<Application>()

    /** Подтвердить введённый борт. true — сохранён и машина для карты выбрана; false — ошибка. */
    fun confirmBoard(input: String): Boolean {
        val board = input.trim().toIntOrNull()
        if (board == null || input.length != 4) return false
        if (Repo.vehicleForBoard(board) == null) return false
        Repo.setBoardNumber(board)   // машина для температуры на карте = введённый борт
        return true
    }
    fun startShift() {
        // новая смена — загруженный путь больше не нужен на экране
        hideImported()
        try {
            ContextCompat.startForegroundService(
                app, Intent(app, TrackerService::class.java).setAction(TrackerService.ACTION_START)
            )
        } catch (e: Exception) {
            message.value = "Не удалось начать смену: ${e.message}"
        }
    }

    /** Стоп: сервис закрывает открытые зоны и дописывает маршрут, затем выгружаем CSV (как в Track). */
    fun stopShift() {
        app.startService(Intent(app, TrackerService::class.java).setAction(TrackerService.ACTION_STOP))
        viewModelScope.launch {
            TrackerState.recording.first { !it }
            exportRoute()
        }
    }

    /**
     * Выход из приложения: завершаем сессию входа борта (окно ввода появится снова),
     * останавливаем смену, если она идёт, и закрываем Activity (возврат на домашний экран).
     */
    fun exitApp(activity: android.app.Activity) {
        if (TrackerState.recording.value) {
            app.startService(Intent(app, TrackerService::class.java).setAction(TrackerService.ACTION_STOP))
        }
        // сессия входа борта завершается — номер обнуляется, окно ввода покажется заново
        Repo.clearBoard()
        activity.finishAffinity()
    }

    /** Кнопка «Скрыть путь»: убрать загруженный трек и его метки с карты. */
    fun hideImported() {
        importedPoints.value = emptyList()
        importedMarks.value = emptyList()
    }

    fun say(text: String) {
        message.value = text
    }

    fun consumeMessage() {
        message.value = null
    }

    fun syncNow() {
        if (!TrackerState.online.value) {
            message.value = "Нет связи — проходы отправятся автоматически, когда она появится"
        } else {
            Uploader.syncNow()
            message.value = "Отправка запущена"
        }
    }

    /**
     * Маршрут смены в Загрузки. Формат: time,lat,lon,source,minor
     *  - строки GPS/BEACON — точки маршрута (minor пустой);
     *  - строки PASS — проходы меток смены в точке пика сигнала (minor = номер метки),
     *    чтобы при загрузке файла метки показывались на пути.
     */
    fun exportRoute() {
        val points = TrackerState.route.value
        if (points.isEmpty()) {
            message.value = "Нет точек маршрута для сохранения"
            return
        }
        val start = TrackerState.shiftStart.value
        val marks = TrackerState.passes.value
            .filter { it.entryTime >= start }
            .mapNotNull { passMark(it) }
            .sortedBy { it.timeMs }
        val csv = buildString {
            appendLine("time,lat,lon,source,minor")
            points.forEach { appendLine("${it.timeMs},${it.lat},${it.lon},${it.source.name},") }
            marks.forEach { appendLine("${it.timeMs},${it.lat},${it.lon},PASS,${it.minor}") }
        }
        saveToDownloads("track_${stamp()}.csv", "text/csv", csv)
    }

    /** Проходы смены в Загрузки — тот же JSON, что уходит на сервер (запасной путь без связи). */
    fun exportPasses() {
        val start = TrackerState.shiftStart.value
        val list = TrackerState.passes.value.filter { it.entryTime >= start }.reversed()
        if (list.isEmpty()) {
            message.value = "Проходов за смену нет"
            return
        }
        saveToDownloads("passes_${stamp()}.json", "application/json", Uploader.buildJson(list))
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

    private fun saveToDownloads(fileName: String, mime: String, text: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val resolver = app.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: return@withContext false
                    resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            message.value = if (ok) "Сохранено: Загрузки/$fileName" else "Не удалось сохранить $fileName"
        }
    }

    /** Где показать проход на карте: пик с GPS, иначе выход/вход, иначе известная позиция метки. */
    private fun passMark(p: PassRecord): PassMark? {
        val lat = p.peakLat ?: p.exitLat ?: p.entryLat
        val lon = p.peakLon ?: p.exitLon ?: p.entryLon
        if (lat != null && lon != null) return PassMark(p.minor, p.peakTime, lat, lon)
        val pos = Repo.beaconPosition(p.minor) ?: return null
        return PassMark(p.minor, p.peakTime, pos.first, pos.second)
    }

    /**
     * Направление движения по загруженному треку: какая из пары 108/109 должна быть показана.
     * Определяется по краям 104/105 (они однозначны, в отличие от накладывающихся 108/109):
     *  - сначала 104, потом 105 → показать 108;
     *  - сначала 105, потом 104 → показать 109;
     *  - крайние метки не встретились → направление неизвестно (показывать обе нельзя, показываем 108).
     */
    private fun shownOverlapMinor(marks: List<PassMark>): Int {
        val a = marks.indexOfFirst { it.minor == Config.BEACON_A_DIRECTION }
        val b = marks.indexOfFirst { it.minor == Config.BEACON_B_DIRECTION }
        if (a < 0 || b < 0) return Config.BEACON_FORWARD_SHOWN
        return if (a < b) Config.BEACON_FORWARD_SHOWN else Config.BEACON_BACKWARD_SHOWN
    }

    /**
     * Загрузка трека из CSV для сравнения (из Track). Понимает и старый формат time,lat,lon.
     * Метки на пути: из строк PASS в файле; если их нет (старый файл) — из проходов,
     * сохранённых на этом телефоне за то же время, что и трек.
     */
    fun importTrack(uri: Uri) {
        viewModelScope.launch {
            val points = mutableListOf<TrackPoint>()
            val fileMarks = mutableListOf<PassMark>()
            val ok = withContext(Dispatchers.IO) {
                val text = (try {
                    app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                } catch (e: Exception) {
                    null
                }) ?: return@withContext false
                text.lineSequence().drop(1).filter { it.isNotBlank() }.forEach { line ->
                    val p = line.split(",")
                    if (p.size < 3) return@forEach
                    val t = p[0].trim().toLongOrNull() ?: return@forEach
                    val lat = p[1].trim().toDoubleOrNull() ?: return@forEach
                    val lon = p[2].trim().toDoubleOrNull() ?: return@forEach
                    when (p.getOrNull(3)?.trim()) {
                        "PASS" -> p.getOrNull(4)?.trim()?.toIntOrNull()?.let { minor ->
                            fileMarks.add(PassMark(minor, t, lat, lon))
                        }
                        PointSource.BEACON.name -> points.add(TrackPoint(t, lat, lon, PointSource.BEACON))
                        else -> points.add(TrackPoint(t, lat, lon))
                    }
                }
                true
            }
            when {
                !ok -> message.value = "Не удалось прочитать файл"
                points.isEmpty() -> message.value = "В файле нет валидных точек"
                else -> {
                    // тот же фильтр отлётов, что и при записи; зону не проверяем —
                    // трек может быть записан где угодно (например, на эмуляторе).
                    // Точки по меткам (BEACON) не фильтруем: это не GPS.
                    val filter = OutlierFilter<TrackPoint>(
                        resyncMs = Config.IMPORT_RESYNC_MS, useArea = false
                    )
                    val clean = points.sortedBy { it.timeMs }.flatMap { p ->
                        if (p.source == PointSource.BEACON) listOf(p)
                        else filter.push(
                            OutlierFilter.Sample(p.timeMs, p.lat, p.lon, Config.IMPORT_ACCURACY_M, p)
                        ).map { it.ref }
                    }
                    val marks = if (clean.isEmpty()) emptyList() else
                    (fileMarks.ifEmpty {
                        val from = clean.first().timeMs
                        val to = clean.last().timeMs
                        TrackerState.passes.value
                            .filter { it.peakTime in from..to }
                            .mapNotNull { passMark(it) }
                    }).sortedBy { it.timeMs }
                    // 108 и 109 стоят рядом и накладываются: показываем только одну из них —
                    // ту, что соответствует направлению (по краям 104/105).
                    val shownMarks = marks.filter { it.minor !in Config.BEACON_OVERLAP_MINORS } +
                            marks.filter { it.minor == shownOverlapMinor(marks) }
                    importedPoints.value = clean
                    importedMarks.value = shownMarks
                    val dropped = points.size - clean.size
                    val summary = buildString {
                        append("Загружено точек: ${clean.size}")
                        if (marks.isNotEmpty()) append(", меток: ${marks.size}")
                        if (dropped > 0) append(", отброшено отлётов: $dropped")
                    }
                    message.value = summary
                    // Дублируем в ленту диагностики: она видна постоянно внизу экрана,
                    // поэтому результат импорта не потеряется, даже если snackbar не заметили.
                    TrackerState.log(summary.replace("\n", " · "))
                }
            }
        }
    }
}
