package it.stagepilot.app.core

/* "3:40" → 220 secondi. Qualunque altra cosa → 0. */
fun secs(d: String?): Int {
    val m = Regex("""^(\d+):(\d{1,2})$""").find((d ?: "").trim()) ?: return 0
    val minutes = m.groupValues[1].toIntOrNull() ?: return 0
    val seconds = m.groupValues[2].toIntOrNull() ?: return 0
    if (seconds !in 0..59 || minutes > 10000) return 0
    return minutes * 60 + seconds
}

fun mmss(t: Int): String = "${t / 60}:${(t % 60).toString().padStart(2, '0')}"

fun signed(t: Int): String = (if (t < 0) "−" else "+") + mmss(kotlin.math.abs(t))

/** Tap tempo: calcola i BPM dalla media degli ultimi intervalli validi (max 8).
 *  Una pausa oltre 2,5 secondi azzera la sequenza precedente. */
fun bpmFromTaps(taps: List<Long>): Int? {
    if (taps.size < 2) return null
    val recent = ArrayDeque<Long>()
    recent.addFirst(taps.last())
    for (i in taps.lastIndex - 1 downTo 0) {
        if (recent.size >= 9) break
        if (recent.first() - taps[i] > 2500L) break
        recent.addFirst(taps[i])
    }
    if (recent.size < 2) return null
    val avgMs = (recent.last() - recent.first()).toDouble() / (recent.size - 1)
    if (avgMs <= 0.0) return null
    return kotlin.math.round(60_000.0 / avgMs).toInt().coerceIn(30, 300)
}

/** Punto (secondi -> pixel Y) usato per lo scorrimento guidato da ancore a tempo. */
data class ScrollPoint(val sec: Double, val y: Float)

/** Costruisce una curva monotona (tempo -> Y) a partire dalle ancore salvate e dagli offset reali sullo schermo. */
fun buildAnchorPoints(
    cues: List<it.stagepilot.app.data.TimeAnchor>,
    lineOffsets: Map<Int, Int>,
    maxScroll: Float,
    totalDurSecs: Int,
): List<ScrollPoint> {
    if (cues.isEmpty() || maxScroll <= 0f) return emptyList()
    val mapped = cues
        .filter { it.sec >= 0.0 && it.line in lineOffsets }
        .sortedBy { it.sec }
        .map { ScrollPoint(it.sec, lineOffsets[it.line]!!.toFloat().coerceIn(0f, maxScroll)) }
    if (mapped.isEmpty()) return emptyList()
    val out = ArrayList<ScrollPoint>()
    if (mapped.first().sec > 0.0) out.add(ScrollPoint(0.0, 0f))
    for (p in mapped) {
        if (out.isNotEmpty() && p.sec <= out.last().sec) {
            out[out.lastIndex] = ScrollPoint(p.sec, maxOf(out.last().y, p.y))
        } else {
            out.add(ScrollPoint(p.sec, if (out.isEmpty()) p.y else maxOf(out.last().y, p.y)))
        }
    }
    val endSec = if (totalDurSecs > out.last().sec + 1.0) totalDurSecs.toDouble() else out.last().sec + 12.0
    if (out.last().y < maxScroll) out.add(ScrollPoint(endSec, maxScroll))
    return out
}

/** Interpola la posizione verticale (in pixel) al secondo `t` lungo le ancore a tempo. */
fun scrollYAtTime(t: Double, points: List<ScrollPoint>, maxScroll: Float): Float {
    if (points.isEmpty() || maxScroll <= 0f) return 0f
    if (t <= points.first().sec) return points.first().y.coerceIn(0f, maxScroll)
    if (t >= points.last().sec) return points.last().y.coerceIn(0f, maxScroll)
    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        if (t <= b.sec) {
            val span = (b.sec - a.sec).coerceAtLeast(0.001)
            val frac = ((t - a.sec) / span).coerceIn(0.0, 1.0)
            return (a.y + (b.y - a.y) * frac.toFloat()).coerceIn(0f, maxScroll)
        }
    }
    return points.last().y.coerceIn(0f, maxScroll)
}

/** Inverso: stima il secondo corrispondente alla posizione verticale attuale (per riprendere dopo un drag manuale). */
fun timeAtScrollY(y: Float, points: List<ScrollPoint>): Double {
    if (points.isEmpty()) return 0.0
    if (y <= points.first().y) return points.first().sec
    if (y >= points.last().y) return points.last().sec
    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        if (y <= b.y) {
            val dy = b.y - a.y
            if (dy <= 0.5f) return a.sec
            val frac = ((y - a.y) / dy).toDouble().coerceIn(0.0, 1.0)
            return a.sec + (b.sec - a.sec) * frac
        }
    }
    return points.last().sec
}
