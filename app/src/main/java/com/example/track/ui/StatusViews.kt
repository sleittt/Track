package com.example.track.ui

import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.track.map.OfflineMap
import com.example.track.model.ActivePass
import com.example.track.model.GpsInfo
import com.example.track.model.GpsState
import com.example.track.model.NearbyBeacon
import com.example.track.model.PassRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Цвета и мелкие элементы экрана: индикаторы, строка прохода, тексты статусов. */

internal val GREEN = Color(0xFF388E3C)
internal val ORANGE = Color(0xFFF57C00)
internal val RED = Color(0xFFD32F2F)
internal val GRAY = Color(0xFF9E9E9E)


@Composable
internal fun StatusRow(
    recording: Boolean,
    gps: GpsInfo,
    bleOn: Boolean,
    online: Boolean,
    pending: Int,
    boardNumber: Int = 0,
    onExit: () -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // наименование борта — первой строкой, где раньше стояла отметка GPS
        if (boardNumber > 0) {
            Text(
                "ТС $boardNumber",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
        }
        val gpsColor: Color
        val gpsText: String
        when {
            gps.state == GpsState.OK -> {
                gpsColor = GREEN
                gpsText = "±${gps.accuracyM?.toInt() ?: "?"} м" +
                        if (gps.satellites > 0) " · ${gps.satellites} спутн." else ""
            }
            gps.state == GpsState.OFF -> { gpsColor = RED; gpsText = "выключен" }
            gps.approxAccuracyM != null -> {
                gpsColor = ORANGE
                gpsText = "нет · примерно ±${gps.approxAccuracyM.toInt()} м"
            }
            else -> {
                gpsColor = ORANGE
                gpsText = "ищу спутники" + if (gps.satellites > 0) " · ${gps.satellites} спутн." else ""
            }
        }
        Indicator("GPS", gpsText, gpsColor)
        Indicator(
            "Метки",
            when { !recording -> "—"; bleOn -> "скан идёт"; else -> "BT выкл" },
            when { !recording -> GRAY; bleOn -> GREEN; else -> RED }
        )
        Indicator(
            "Связь",
            (if (online) "есть" else "нет") + if (pending > 0) " · в очереди $pending" else "",
            if (online) GREEN else RED
        )
        // кнопка «Выход» (крестик): завершить вход по борту и выйти из приложения
        Text(
            "✕",
            color = GRAY,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .align(Alignment.CenterVertically)
                .clickable(onClick = onExit)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
internal fun Indicator(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.labelSmall, color = GRAY)
        }
    }
}

@Composable
internal fun PassRow(p: PassRecord) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "${p.minor}",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.width(44.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                "${hms(p.entryTime)} → ${hms(p.exitTime)} · пик ${p.peakRssi} dBm",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                if (p.gpsOk) "с координатами" else "без GPS (только метка)",
                style = MaterialTheme.typography.labelSmall,
                color = if (p.gpsOk) GRAY else ORANGE
            )
        }
        Text(
            if (p.sent) "✓ отправлен" else "в очереди",
            style = MaterialTheme.typography.labelSmall,
            color = if (p.sent) GREEN else ORANGE
        )
    }
    HorizontalDivider()
}

internal val hmsFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
internal fun hms(t: Long): String = hmsFmt.format(Date(t))

internal fun mapStatusText(s: OfflineMap.State): String = when {
    s.bundled -> "Карта Пензы встроена в приложение — работает без интернета"
    s.running -> "Скачиваю карту Пензы: ${s.done} из ${s.total}…"
    s.savedTiles > 0 -> "Карта Пензы офлайн: есть (${
        SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(s.savedAt))
    }${if (s.errors > 0) ", не скачано ${s.errors}" else ""})"
    else -> "Карта Пензы офлайн: не скачана (Ещё → Скачать карту Пензы)"
}

internal fun nearbyText(nearby: Map<Int, NearbyBeacon>, active: Map<Int, ActivePass>): String {
    if (nearby.isEmpty() && active.isEmpty()) return "Метки рядом: нет"
    val minors = (nearby.keys + active.keys).sorted()
    return "Метки рядом: " + minors.joinToString(", ") { m ->
        val rssi = nearby[m]?.rssi ?: active[m]?.lastRssi
        val inZone = if (m in active) " в зоне" else ""
        "$m (${rssi ?: "?"} dBm$inZone)"
    }
}

internal fun isLocationEnabled(context: Context): Boolean =
    (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled

internal fun isBluetoothOn(context: Context): Boolean =
    (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)
        ?.adapter?.isEnabled == true

