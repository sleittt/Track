package com.example.track.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.track.Config
import com.example.track.data.Repo
import com.example.track.data.TrackerState
import com.example.track.model.TelemetryStatus
import com.example.track.model.VehicleTelemetry
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

// Палитра приборной панели (тёмная, с зелёными акцентами — как на примере)
private val DASH_BG = Color(0xFF101412)
private val DASH_PANEL = Color(0xFF1C2420)
private val DASH_GREEN = Color(0xFF7CC242)
private val DASH_TEXT = Color(0xFFF2F5F3)
private val DASH_MUTED = Color(0xFF8E9A93)
private val DASH_RED = Color(0xFFE53935)
private val DASH_YELLOW = Color(0xFFFDD835)

/** Данные API старше этого считаем устаревшими. */
private const val TELEMETRY_FRESH_MS = 60_000L

/**
 * Экран «Приборы». ВСЕ показатели — только из API АСМ ЭРА (TrackerState.telemetry),
 * GPS и данные нашего приложения здесь не используются. Своё здесь только часы и дата.
 *  - машина «Приборов» выбирается нажатием на госномер вверху (список Config.ERA_VEHICLES),
 *    а температура на КАРТЕ всегда относится к введённому при входе борту (независимо от выбора);
 *  - скорость, обороты, нагрузка, температура ОЖ, топливо, пробег — последнее сообщение
 *    трекера машины (Tracks.recentPoints, поля CAN);
 *  - данные поездки — заготовка: метод API для них ещё не подключён, пока «—».
 * API опрашивается всё время, пока приложение живо (TelemetryPoller стартует в MainActivity),
 * чтобы температура и приборы обновлялись и без захода на этот экран.
 * В альбомной ориентации раскладка как на примере: слева поездка, в центре спидометр,
 * справа двигатель. В портретной — всё друг под другом.
 */
@Composable
fun DashboardScreen(outerPadding: PaddingValues = PaddingValues()) {
    val telemetryRaw by TrackerState.telemetry.collectAsState()
    val status by TrackerState.telemetryStatus.collectAsState()
    val vehicle by TrackerState.selectedVehicle.collectAsState()

    // опрос API запускается в MainActivity (на весь процесс) — температура/приборы
    // обновляются и без захода на этот экран (см. TelemetryPoller.start)

    // часы и «свежесть» данных обновляем раз в секунду
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    // устаревшие данные не показываем как текущие
    val t = telemetryRaw?.takeIf { now - it.updatedAt <= TELEMETRY_FRESH_MS }

    val trip = listOf(
        StatItem("⏱", "Длительность", t?.tripDurationSec?.let { formatDuration(it * 1000) } ?: "—"),
        StatItem("🛣", "Дистанция", t?.tripDistanceKm?.let { "%.1f км".format(it) } ?: "—"),
        StatItem("⤒", "Макс. скорость", t?.maxSpeedKmh?.let { "${it.toInt()} км/ч" } ?: "—"),
        StatItem("≈", "Ср. скорость", t?.avgSpeedKmh?.let { "${it.toInt()} км/ч" } ?: "—"),
        StatItem("🕘", "Начало поездки", t?.tripStart?.let { fmt("HH:mm:ss", it) } ?: "—"),
        StatItem("📅", "Дата", fmt("dd.MM.yyyy", now)),
    )

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(DASH_BG)
            .padding(outerPadding)
            .padding(8.dp)
    ) {
        val landscape = maxWidth > maxHeight
        if (landscape) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.weight(0.27f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) { trip.forEach { StatCard(it, Modifier.weight(1f)) } }

                Column(
                    Modifier.weight(0.46f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    TopLine(now, t, vehicle)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Speedometer(t?.speedKmh, Config.DASH_MAX_SPEED_KMH)
                    }
                }

                Column(
                    Modifier.weight(0.27f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) { EnginePanel(t, status, Modifier.weight(1f)) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TopLine(now, t, vehicle)
                Box(Modifier.fillMaxWidth().widthIn(max = 420.dp), contentAlignment = Alignment.Center) {
                    Speedometer(t?.speedKmh, Config.DASH_MAX_SPEED_KMH)
                }
                trip.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { StatCard(it, Modifier.weight(1f).height(64.dp)) }
                    }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EnginePanel(t, status, Modifier.height(64.dp))
                }
            }
        }
    }
}

// ================= Верхняя строка =================

@Composable
private fun TopLine(now: Long, t: VehicleTelemetry?, vehicle: Config.EraVehicle) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // госномер машины «Приборов»: нажать — выбрать другую машину
        // (температура на карте при этом НЕ меняется: она всегда от введённого борта)
        var menu by remember { mutableStateOf(false) }
        Box {
            Text(
                "${vehicle.plate} ▾", color = DASH_TEXT, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier
                    .background(DASH_PANEL, RoundedCornerShape(6.dp))
                    .clickable { menu = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Config.ERA_VEHICLES.forEach { v ->
                    DropdownMenuItem(
                        text = { Text(if (v.uuid == vehicle.uuid) "✓ ${v.plate}" else v.plate) },
                        onClick = {
                            menu = false
                            Repo.selectVehicle(v)
                        }
                    )
                }
            }
        }
        val (stateText, stateColor) = when (t?.state) {
            4 -> "в движении" to DASH_GREEN
            2 -> "остановка" to DASH_YELLOW
            3 -> "стоянка" to DASH_YELLOW
            1 -> "отключена" to DASH_RED
            0 -> "нет данных" to DASH_MUTED
            else -> "—" to DASH_MUTED
        }
        Text(stateText, color = stateColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(fmt("HH:mm", now), color = DASH_TEXT, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

// ================= Карточки поездки =================

private data class StatItem(val icon: String, val label: String, val value: String)

@Composable
private fun StatCard(item: StatItem, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(DASH_PANEL, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(item.icon, fontSize = 20.sp, color = DASH_TEXT)
        Spacer(Modifier.size(10.dp))
        Column {
            Text(item.label, color = DASH_MUTED, fontSize = 11.sp, maxLines = 1)
            Text(item.value, color = DASH_TEXT, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

// ================= Панель двигателя (CAN машины из API) =================

@Composable
private fun EnginePanel(t: VehicleTelemetry?, status: TelemetryStatus, itemModifier: Modifier) {
    // значок связи с API (на примере — «OBD»): статус опроса и время данных с борта
    Column(
        itemModifier
            .fillMaxWidth()
            .background(if (status.ok && t != null) DASH_GREEN else DASH_PANEL, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val onColor = if (status.ok && t != null) Color.Black else DASH_MUTED
        Text(status.text, color = onColor, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        t?.recordTime?.let {
            Text("данные с борта ${fmt("HH:mm:ss", it)}", color = onColor, fontSize = 10.sp, maxLines = 1)
        }
    }
    MetricCard(
        "Обороты", t?.rpm?.let { "%.1f".format(it / 1000f) }, "×1000 об/мин",
        fraction = t?.rpm?.let { it / 8000f }, modifier = itemModifier
    )
    MetricCard(
        "Нагрузка двигателя", t?.engineLoadPct?.toString(), "%",
        fraction = t?.engineLoadPct?.let { it / 100f }, modifier = itemModifier
    )
    MetricCard(
        "Температура ОЖ", t?.coolantTempC?.toString(), "°C",
        fraction = t?.coolantTempC?.let { (it - 40) / 80f }, modifier = itemModifier
    )
    val litres = t?.fuelLevelL
    val percent = t?.fuelPercent
    MetricCard(
        "Топливо",
        litres?.let { "%.0f".format(it) } ?: percent?.toString(),
        when {
            litres != null && percent != null -> "л · $percent%"
            litres != null -> "л"
            else -> "%"
        },
        modifier = itemModifier
    )
    MetricCard("Пробег", t?.odometerKm?.let { "%.0f".format(it) }, "км", modifier = itemModifier)
    MetricCard(
        "Температура салона",
        t?.cabinTempC?.let { "%.1f".format(it) },
        "°C",
        fraction = t?.cabinTempC?.let { (it + 10) / 40f }, modifier = itemModifier
    )
    MetricCard("Напряжение", t?.voltageV?.let { "%.1f".format(it) }, "В", modifier = itemModifier)
    MetricCard(
        "Наработка",
        t?.engineHours?.let { "%.1f".format(it) },
        "ч",
        modifier = itemModifier
    )
}

/** Показатель с необязательной полосой (зелёный → жёлтый → красный, как на примере). */
@Composable
private fun MetricCard(
    label: String,
    value: String?,
    unit: String,
    fraction: Float? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(DASH_PANEL, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(label, color = DASH_MUTED, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Text(value ?: "—", color = DASH_TEXT, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.size(3.dp))
            Text(unit, color = DASH_MUTED, fontSize = 11.sp)
        }
        if (fraction != null) {
            val f = fraction.coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp)) {
                drawRect(Color(0xFF2E3530))
                val color = when {
                    f < 0.6f -> DASH_GREEN
                    f < 0.85f -> DASH_YELLOW
                    else -> DASH_RED
                }
                drawRect(color, size = Size(size.width * f, size.height))
            }
        }
    }
}

// ================= Спидометр =================

/**
 * Круглый спидометр: дуга 270° от 0 (слева внизу) до maxKmh (справа внизу),
 * деления через 10, подписи через 20, красная стрелка, цифровая скорость в центре.
 */
@Composable
fun Speedometer(speedKmh: Float?, maxKmh: Int, modifier: Modifier = Modifier) {
    val target = (speedKmh ?: 0f).coerceIn(0f, maxKmh.toFloat())
    val animated by animateFloatAsState(target, animationSpec = tween(400), label = "speed")

    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val digitsSp = with(density) { (maxWidth * 0.2f).toSp() }
        val unitSp = with(density) { (maxWidth * 0.06f).toSp() }

        Canvas(Modifier.fillMaxSize()) {
            val startAngle = 135f
            val sweep = 270f
            val outer = size.minDimension / 2f
            val stroke = outer * 0.06f
            val r = outer - stroke
            val arcTopLeft = Offset(center.x - r, center.y - r)
            val arcSize = Size(r * 2, r * 2)

            fun polar(angleDeg: Float, radius: Float): Offset {
                val a = Math.toRadians(angleDeg.toDouble())
                return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
            }

            drawCircle(Color(0xFF181D1A), radius = outer)
            // шкала и заполненная часть
            drawArc(Color(0xFF2E3530), startAngle, sweep, false, arcTopLeft, arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(DASH_GREEN, startAngle, sweep * animated / maxKmh, false, arcTopLeft, arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))

            // деления и подписи
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = DASH_TEXT.toArgb()
                textSize = r * 0.1f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            for (v in 0..maxKmh step 10) {
                val a = startAngle + sweep * v / maxKmh
                val major = v % 20 == 0
                val from = r - stroke * (if (major) 2.2f else 1.5f)
                drawLine(
                    if (major) DASH_TEXT else DASH_MUTED,
                    polar(a, from), polar(a, r - stroke * 0.9f),
                    strokeWidth = if (major) stroke * 0.35f else stroke * 0.2f
                )
                if (major) {
                    val p = polar(a, r - stroke * 3.6f)
                    drawIntoCanvas {
                        it.nativeCanvas.drawText(v.toString(), p.x, p.y + labelPaint.textSize / 3f, labelPaint)
                    }
                }
            }

            // стрелка (снаружи центрального диска)
            val needleAngle = startAngle + sweep * animated / maxKmh
            drawLine(
                DASH_RED, polar(needleAngle, r * 0.6f), polar(needleAngle, r - stroke * 1.2f),
                strokeWidth = stroke * 0.55f, cap = StrokeCap.Round
            )
            // центральный диск
            drawCircle(Color(0xFF0B0E0C), radius = r * 0.55f)
            drawCircle(DASH_GREEN.copy(alpha = 0.6f), radius = r * 0.55f, style = Stroke(stroke * 0.3f))
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                speedKmh?.let { "${it.toInt()}" } ?: "—",
                color = DASH_TEXT, fontSize = digitsSp, fontWeight = FontWeight.Bold
            )
            Text("км/ч", color = DASH_MUTED, fontSize = unitSp)
        }
    }
}

// ================= Форматирование =================

private fun fmt(pattern: String, t: Long): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(t))

private fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}
