package com.example.track.location

import com.example.track.Config

/**
 * Отсев «отлётов» — точек, куда троллейбус физически не мог попасть
 * (сотни метров за пару секунд и т.п.).
 *
 * Скачок оценивается ОДИН РАЗ — в момент появления, по скорости от последней
 * принятой точки. Сколько бы времени ни прошло потом, отлёт отлётом и останется.
 *
 *  1. Скорость (расстояние − погрешность обеих точек) / время ≤ Config.MAX_SPEED_MS
 *     → точка принимается сразу, без задержки.
 *  2. Быстрее → точка откладывается. Если следующие фиксы вернулись к нормальному
 *     положению — отложенные выбрасываются (короткий выброс, самый частый случай).
 *  3. Если GPS упорно стоит на новом месте TELEPORT_FIXES (5) фиксов подряд — значит,
 *     сам телефон уже там (или раньше ошибалась старая точка). Принимаем, но как НОВЫЙ
 *     УЧАСТОК: невозможный переход не рисуется и не входит в пройденное расстояние (Geo).
 *  4. На старте и после паузы GPS дольше resyncMs нужно CONFIRM_FIXES (3) согласованных
 *     фикса; переход от старой точки проверяется по скорости в момент первого из них.
 *
 * Один и тот же класс работает на живом GPS, на маркере «я здесь» и на загруженных CSV.
 */
class OutlierFilter<T>(
    /** Пауза, после которой новая точка требует подтверждения. */
    private val resyncMs: Long = Config.GPS_LOST_AFTER_MS,
    private val useArea: Boolean = Config.REJECT_OUTSIDE_AREA
) {
    class Sample<T>(
        val timeMs: Long,
        val lat: Double,
        val lon: Double,
        val accuracyM: Float,
        val ref: T
    )

    private var anchor: Sample<T>? = null
    private var pending = mutableListOf<Sample<T>>()

    /** Сколько точек отброшено как отлёты. */
    var rejected = 0
        private set

    /** Сколько раз начинали новый участок после устойчивого скачка. */
    var teleports = 0
        private set

    /** Последняя причина отбрасывания — для ленты событий. */
    var lastReason: String? = null
        private set

    fun reset() {
        anchor = null
        pending = mutableListOf()
    }

    /** Возвращает точки, которые принимаются прямо сейчас (0, 1 или пачка подтверждённых). */
    fun push(s: Sample<T>): List<Sample<T>> {
        if (useArea && !inArea(s)) {
            reject("вне зоны работы")
            return emptyList()
        }
        val a = anchor
        if (a != null && s.timeMs <= a.timeMs) {
            reject("время точки раньше предыдущей")
            return emptyList()
        }

        // обычный случай: GPS идёт без пауз, точка достижима от якоря
        if (a != null && s.timeMs - a.timeMs <= resyncMs && reachable(a, s)) {
            anchor = s
            dropPending()
            return listOf(s)
        }

        if (a != null && !reachable(a, s)) {
            val d = Geo.meters(a.lat, a.lon, s.lat, s.lon)
            val dt = (s.timeMs - a.timeMs) / 1000.0
            lastReason = "скачок ${"%.0f".format(d)} м за ${"%.0f".format(dt)} с " +
                    "(${"%.0f".format(d / dt.coerceAtLeast(1.0) * 3.6)} км/ч)"
        }

        // копим кандидатов, согласованных между собой
        val last = pending.lastOrNull()
        if (last != null && s.timeMs - last.timeMs <= resyncMs && reachable(last, s)) {
            pending.add(s)
        } else {
            dropPending()
            pending.add(s)
        }
        // GPS может «залипнуть» в неверном месте надолго — храним только последние кандидаты
        if (pending.size > MAX_PENDING) {
            pending.removeAt(0)
            rejected++
        }

        // «нормальное» подтверждение: старт/после паузы, и переход к ним физически возможен
        val first = pending.first()
        val normal = pending.size >= Config.CONFIRM_FIXES && (a == null || reachable(a, first))
        // GPS упорно стоит на новом месте — принимаем как новый участок (линия не рисуется),
        // НО только если туда физически можно было доехать от якоря. Иначе это дальний отлёт
        // (даже согласованная группа точек вдалеке — напр. Чебоксары) — не принимаем.
        val teleport = pending.size >= Config.TELEPORT_FIXES && (a == null || reachable(a, first))
        if (normal || teleport) {
            if (!normal) {
                teleports++
                lastReason = "GPS ${pending.size} с стоит на новом месте — начат новый участок без линии"
            }
            val accepted = pending
            pending = mutableListOf()
            anchor = accepted.last()
            return accepted
        }
        return emptyList()
    }

    private fun dropPending() {
        // кандидаты, которые так и не приняли, — это и есть отлёты
        if (pending.isNotEmpty()) {
            rejected += pending.size
            pending = mutableListOf()
        }
    }

    private fun reject(reason: String) {
        rejected++
        lastReason = reason
    }

    /** Можно ли доехать из a в b за прошедшее между ними время. */
    private fun reachable(a: Sample<T>, b: Sample<T>): Boolean {
        val dt = ((b.timeMs - a.timeMs) / 1000.0).coerceAtLeast(1.0)
        val d = Geo.meters(a.lat, a.lon, b.lat, b.lon) - a.accuracyM - b.accuracyM
        return d <= Config.MAX_SPEED_MS * dt
    }

    private companion object {
        const val MAX_PENDING = 30
    }

    private fun inArea(s: Sample<T>) =
        s.lat in Config.AREA_SOUTH..Config.AREA_NORTH && s.lon in Config.AREA_WEST..Config.AREA_EAST
}
