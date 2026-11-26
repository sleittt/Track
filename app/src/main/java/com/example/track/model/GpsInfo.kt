package com.example.track.model

enum class GpsState { OK, NO_FIX, OFF }

data class GpsInfo(
    val state: GpsState = GpsState.NO_FIX,
    val satellites: Int = 0,
    val accuracyM: Float? = null,
    val lastFixAgeMs: Long? = null,
    /** Точность примерного места (Wi-Fi/вышки), если GPS нет, а оно есть. */
    val approxAccuracyM: Float? = null
)
