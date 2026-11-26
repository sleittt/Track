package com.example.track.location

import android.location.Location
import com.example.track.Config
import com.example.track.model.PointSource
import com.example.track.model.TrackPoint
import org.osmdroid.util.GeoPoint

/** Геометрия маршрута: расстояние и разбиение на отрезки для отрисовки. */
object Geo {

    data class Segment(val source: PointSource, val points: List<GeoPoint>)

    fun meters(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Float {
        val r = FloatArray(1)
        Location.distanceBetween(aLat, aLon, bLat, bLon, r)
        return r[0]
    }

    private fun meters(a: TrackPoint, b: TrackPoint) = meters(a.lat, a.lon, b.lat, b.lon)

    /**
     * Разрыв — эти точки не соединяем и не считаем в расстояние:
     *  - GPS пропадал надолго и точка «прыгнула»;
     *  - переход физически невозможен (новый участок после устойчивого скачка, см. OutlierFilter).
     */
    private fun isGap(a: TrackPoint, b: TrackPoint, dist: Float): Boolean {
        if (a.source != PointSource.GPS || b.source != PointSource.GPS) return false
        val dtMs = b.timeMs - a.timeMs
        if (dist > Config.GAP_DIST_M && dtMs > Config.GAP_TIME_MS) return true
        val dt = (dtMs / 1000.0).coerceAtLeast(1.0)
        return dist - 2 * Config.GPS_MAX_ACCURACY_M > Config.MAX_SPEED_MS * dt
    }

    fun distance(points: List<TrackPoint>): Float {
        var sum = 0f
        for (i in 1 until points.size) {
            val d = meters(points[i - 1], points[i])
            if (!isGap(points[i - 1], points[i], d)) sum += d
        }
        return sum
    }

    /**
     * Отрезки для карты. Отрезок, у которого хоть один конец — позиция метки,
     * рисуется отдельным стилем (пунктир): это «GPS не было, ехали по меткам».
     */
    fun segments(points: List<TrackPoint>): List<Segment> {
        val out = mutableListOf<Segment>()
        if (points.isEmpty()) return out
        var curSource: PointSource? = null
        var cur = mutableListOf<GeoPoint>()

        fun flush() {
            if (cur.size >= 2 && curSource != null) out += Segment(curSource!!, cur)
            cur = mutableListOf()
            curSource = null
        }

        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val d = meters(a, b)
            if (isGap(a, b, d)) { flush(); continue }
            val src = if (a.source == PointSource.BEACON || b.source == PointSource.BEACON)
                PointSource.BEACON else PointSource.GPS
            if (src != curSource) {
                flush()
                curSource = src
                cur.add(a.toGeoPoint())
            }
            cur.add(b.toGeoPoint())
        }
        flush()
        return out
    }
}
