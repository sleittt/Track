package com.example.track.data

import android.location.Location
import kotlinx.coroutines.flow.MutableStateFlow

object TrackStore {
    val points = MutableStateFlow<List<TrackPoint>>(emptyList())
    val status = MutableStateFlow(TrackStat.IDLE)
    val currentLocation = MutableStateFlow<Location?>(null)
    val distanceMeters = MutableStateFlow(0f)
    val gpsError = MutableStateFlow<String?>(null)
    var committedLoc: Location? = null
    var candidateLoc: Location? = null

    fun commitPoint(loc: Location) {
        committedLoc?.let { prev ->
            val r = FloatArray(1)
            Location.distanceBetween(prev.latitude, prev.longitude, loc.latitude, loc.longitude, r)
            val isGap = r[0] > TrackGeometry.GAP_DIST && (loc.time - prev.time) > TrackGeometry.GAP_TIME
            if (!isGap) distanceMeters.value += r[0]
        }
        points.value = points.value + TrackPoint(loc.time, loc.latitude, loc.longitude)
        committedLoc = loc
    }

    // при остановке записи: дописать точку, которая ждала подтверждения
    fun flushCandidate() {
        candidateLoc?.let { commitPoint(it) }
        candidateLoc = null
    }
}