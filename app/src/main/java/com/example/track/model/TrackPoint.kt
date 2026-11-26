package com.example.track.model

import org.osmdroid.util.GeoPoint

/** Откуда взялась точка маршрута: GPS или позиция метки (когда GPS отказал). */
enum class PointSource { GPS, BEACON }

data class TrackPoint(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val source: PointSource = PointSource.GPS
) {
    fun toGeoPoint() = GeoPoint(lat, lon)
}

/** Принятый фикс, которым помечаются вход/пик/выход прохода. */
data class Fix(val lat: Double, val lon: Double, val timeMs: Long)
