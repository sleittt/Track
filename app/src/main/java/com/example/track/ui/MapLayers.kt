package com.example.track.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import com.example.track.Config
import com.example.track.data.Repo
import com.example.track.data.TrackerState
import com.example.track.location.FilteredLocationProvider
import com.example.track.location.Geo
import com.example.track.map.OfflineMap
import com.example.track.model.ActivePass
import com.example.track.model.PassMark
import com.example.track.model.PassRecord
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint
import kotlin.math.ceil
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay


/** Слои карты: маршрут, загруженный трек, проходы меток, маркер «я здесь». */
class MapLayers(context: Context) {
    private val res = context.resources

    val mapView: MapView = MapView(context).apply {
        setTileSource(OfflineMap.tileSource)
        setMultiTouchControls(true)
        // ALWAYS: кнопки +/- видны постоянно (SHOW_AND_FADEOUT прятал их через пару секунд)
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.ALWAYS)
        // во время смены карта открывается там же, где её оставили
        controller.setZoom(TrackerState.mapZoom ?: 15.0)
        val c = TrackerState.mapCenter
        controller.setCenter(
            if (c != null) GeoPoint(c.first, c.second)
            else GeoPoint(Config.PENZA_CENTER_LAT, Config.PENZA_CENTER_LON)
        )
    }

    private val importedLine = Polyline().apply {
        outlinePaint.color = "#1E88E5".toColorInt()
        outlinePaint.strokeWidth = 8f
    }
    /** Метки на загруженном пути: 📍 с номером метки. */
    private val importedMarksLayer = FolderOverlay()
    private val markIcons = HashMap<Int, Triple<BitmapDrawable, Float, Float>>()
    private val routeLayer = FolderOverlay()
    private val passLayer = FolderOverlay()

    // маркер «я здесь» тоже идёт через фильтр отлётов
    val myLocation = MyLocationNewOverlay(FilteredLocationProvider(context), mapView).apply {
        setPersonIcon(createLocationIcon())
    }

    private val iconEntry = circleIcon("#4CAF50".toColorInt(), 34)
    private val iconPeak = circleIcon("#FF9800".toColorInt(), 34)
    private val iconPeakNoGps = circleIcon("#8E24AA".toColorInt(), 34)
    private val iconExit = circleIcon("#F44336".toColorInt(), 24)

    init {
        mapView.overlays.add(importedLine)
        mapView.overlays.add(importedMarksLayer)
        mapView.overlays.add(routeLayer)
        mapView.overlays.add(passLayer)
        mapView.overlays.add(myLocation)
    }

    /** Красная линия — GPS, фиолетовый пунктир — участки, где позиция взята из меток. */
    fun showRoute(route: List<TrackPoint>) {
        routeLayer.items.clear()
        Geo.segments(route).forEach { seg ->
            routeLayer.add(Polyline().apply {
                setPoints(seg.points)
                outlinePaint.strokeWidth = 10f
                if (seg.source == PointSource.GPS) {
                    outlinePaint.color = "#D32F2F".toColorInt()
                } else {
                    outlinePaint.color = "#8E24AA".toColorInt()
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(30f, 20f), 0f)
                }
            })
        }
        mapView.invalidate()
    }

    /** Загруженный путь (синяя линия) и метки на нём: 📍 с подписью номера, например «105». */
    fun showImported(points: List<TrackPoint>, marks: List<PassMark>) {
        importedLine.setPoints(points.map { it.toGeoPoint() })
        importedMarksLayer.items.clear()
        marks.forEach { mark ->
            val (icon, ax, ay) = markIcons.getOrPut(mark.minor) { labelIcon(mark.minor.toString()) }
            val m = Marker(mapView)
            m.position = GeoPoint(mark.lat, mark.lon)
            m.icon = icon
            m.setAnchor(ax, ay)
            m.title = "Метка ${mark.minor}"
            m.snippet = hms(mark.timeMs)
            importedMarksLayer.add(m)
        }
        mapView.invalidate()
    }

    /**
     * Значок «📍105»: булавка и номер справа (чёрный текст с белой обводкой, читается на любой карте).
     * Возвращает значок и точку привязки (острие булавки) в долях ширины/высоты.
     */
    private fun labelIcon(label: String): Triple<BitmapDrawable, Float, Float> {
        val d = res.displayMetrics.density
        val pin = "\uD83D\uDCCD"   // 📍
        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 28f * d }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 16f * d
            typeface = Typeface.DEFAULT_BOLD
            color = android.graphics.Color.BLACK
        }
        val halo = Paint(textPaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * d
            strokeJoin = Paint.Join.ROUND
            color = android.graphics.Color.WHITE
        }
        val fm = pinPaint.fontMetrics
        val pinW = pinPaint.measureText(pin)
        val gap = 2f * d
        val w = pinW + gap + textPaint.measureText(label) + 4f * d
        val h = fm.descent - fm.ascent
        val bmp = createBitmap(ceil(w).toInt(), ceil(h).toInt())
        val canvas = Canvas(bmp)
        val baseline = -fm.ascent
        canvas.drawText(pin, 0f, baseline, pinPaint)
        val tx = pinW + gap
        val ty = h / 2 - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(label, tx, ty, halo)
        canvas.drawText(label, tx, ty, textPaint)
        // острие булавки — по центру её ширины, примерно на базовой линии
        return Triple(BitmapDrawable(res, bmp), (pinW / 2) / w, baseline / h)
    }

    /**
     * Проходы: оранжевый — пик сигнала (с GPS), фиолетовый — проход без GPS
     * в известной позиции метки, красный — точка выхода, зелёный — метка сейчас в зоне.
     */
    fun showPasses(passes: List<PassRecord>, active: Collection<ActivePass>) {
        passLayer.items.clear()
        passes.take(150).forEach { p ->
            val exitLat = p.exitLat
            val exitLon = p.exitLon
            if (exitLat != null && exitLon != null) {
                addMarker(exitLat, exitLon, iconExit, "Выход: метка ${p.minor}", hms(p.exitTime))
            }
            val peakLat = p.peakLat
            val peakLon = p.peakLon
            val snippet = "вход ${hms(p.entryTime)}, пик ${p.peakRssi} dBm в ${hms(p.peakTime)}, выход ${hms(p.exitTime)}"
            if (peakLat != null && peakLon != null) {
                addMarker(peakLat, peakLon, iconPeak, "Метка ${p.minor}", snippet)
            } else {
                Repo.beaconPosition(p.minor)?.let { (lat, lon) ->
                    addMarker(lat, lon, iconPeakNoGps, "Метка ${p.minor} (без GPS)", snippet)
                }
            }
        }
        active.forEach { a ->
            val lat = a.lat
            val lon = a.lon
            if (lat != null && lon != null) {
                addMarker(lat, lon, iconEntry, "Метка ${a.minor} — в зоне", "вход ${hms(a.entryTime)}")
            } else {
                Repo.beaconPosition(a.minor)?.let { (bl, bn) ->
                    addMarker(bl, bn, iconEntry, "Метка ${a.minor} — в зоне", "вход ${hms(a.entryTime)}")
                }
            }
        }
        mapView.invalidate()
    }

    private fun addMarker(lat: Double, lon: Double, icon: BitmapDrawable, title: String, snippet: String) {
        val m = Marker(mapView)
        m.position = GeoPoint(lat, lon)
        m.icon = icon
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        m.title = title
        m.snippet = snippet
        passLayer.add(m)
    }

    private fun circleIcon(color: Int, px: Int): BitmapDrawable {
        val bmp = createBitmap(px, px)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint)
        paint.color = color
        canvas.drawCircle(px / 2f, px / 2f, px / 2f - 3f, paint)
        return BitmapDrawable(res, bmp)
    }

    private fun createLocationIcon(): Bitmap {
        val size = 96
        val bmp = createBitmap(size, size)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = "#2196F3".toColorInt()
        canvas.drawCircle(size / 2f, size / 2f, size / 2.6f, paint)
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(size / 2f, size / 2f, size / 6f, paint)
        return bmp
    }
}
