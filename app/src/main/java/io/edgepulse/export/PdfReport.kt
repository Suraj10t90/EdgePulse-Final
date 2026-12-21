package io.edgepulse.export

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import io.edgepulse.data.SessionEntity
import io.edgepulse.model.Metric
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Renders a summary report: session facts, per-metric statistics and time-series charts. */
class PdfReport(
    private val session: SessionEntity,
    private val stats: SessionStats,
    private val metrics: List<Metric>,
    private val appVersion: String,
) {
    private val document = PdfDocument()
    private var pageNumber = 0
    private lateinit var page: PdfDocument.Page
    private lateinit var canvas: Canvas
    private var y = 0f

    private val ink = 0xFF0B0E13.toInt()
    private val accent = 0xFF12A88A.toInt()
    private val muted = 0xFF6B7380.toInt()
    private val rule = 0xFFDDE1E6.toInt()

    private val title = paint(18f, ink, bold = true)
    private val heading = paint(11f, ink, bold = true)
    private val body = paint(9f, ink)
    private val small = paint(8f, muted)
    private val line = Paint().apply { color = rule; strokeWidth = 0.7f; style = Paint.Style.STROKE }

    private fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
    }

    fun writeTo(out: OutputStream) {
        try {
            newPage()
            header()
            facts()
            statistics()
            charts()
            finishPage()
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    private fun newPage() {
        if (pageNumber > 0) finishPage()
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, pageNumber).create())
        canvas = page.canvas
        y = MARGIN
    }

    private fun finishPage() {
        canvas.drawText("EdgePulse $appVersion", MARGIN, HEIGHT - 24f, small)
        val label = "Page $pageNumber"
        canvas.drawText(label, WIDTH - MARGIN - small.measureText(label), HEIGHT - 24f, small)
        document.finishPage(page)
    }

    private fun ensure(space: Float) {
        if (y + space > HEIGHT - 48f) newPage()
    }

    private fun header() {
        val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; style = Paint.Style.STROKE; strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val path = Path().apply {
            moveTo(MARGIN, y + 12f); rLineTo(7f, 0f); rLineTo(3.5f, -9f); rLineTo(5f, 17f); rLineTo(3.5f, -11f)
            rLineTo(2f, 3f); rLineTo(4f, 0f)
        }
        canvas.drawPath(path, mark)
        canvas.drawText("EdgePulse", MARGIN + 34f, y + 18f, title)
        val sub = "Telemetry session report"
        canvas.drawText(sub, WIDTH - MARGIN - small.measureText(sub), y + 16f, small)
        y += 32f
        canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, line)
        y += 22f
    }

    private fun facts() {
        canvas.drawText(session.name, MARGIN, y, heading.apply { textSize = 14f })
        heading.textSize = 11f
        y += 20f
        val time = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.US)
        val rows = listOf(
            "Started" to time.format(Date(session.startedAt)),
            "Ended" to (session.endedAt?.let { time.format(Date(it)) } ?: "In progress"),
            "Duration" to formatDuration(session.durationMs),
            "Samples" to "${stats.sampleCount} at ${formatInterval(session.intervalMs)}",
            "Probe target" to session.probeTarget,
            "Device" to session.deviceId,
        )
        val columnWidth = (WIDTH - 2 * MARGIN) / 2
        rows.forEachIndexed { i, (label, value) ->
            val x = MARGIN + (i % 2) * columnWidth
            canvas.drawText(label, x, y, small)
            canvas.drawText(clip(value, body, columnWidth - 90f), x + 78f, y, body)
            if (i % 2 == 1) y += 15f
        }
        if (rows.size % 2 == 1) y += 15f
        y += 14f
    }

    private fun statistics() {
        val rows = metrics.filter { it.isNumeric && (stats.stats[it]?.count ?: 0) > 0 }
        canvas.drawText("Summary", MARGIN, y, heading)
        y += 14f
        if (rows.isEmpty()) {
            canvas.drawText("No numeric readings were captured in this session.", MARGIN, y, body)
            y += 20f
            return
        }
        val columns = floatArrayOf(MARGIN, 250f, 325f, 400f, 475f)
        fun headerRow() {
            listOf("Metric", "Min", "Mean", "Max", "Readings").forEachIndexed { i, text ->
                canvas.drawText(text, columns[i], y, small)
            }
            y += 6f
            canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, line)
            y += 13f
        }
        headerRow()
        for (metric in rows) {
            if (y + 16f > HEIGHT - 48f) {
                newPage()
                headerRow()
            }
            val s = stats.stats.getValue(metric)
            val unit = if (metric.unit.isEmpty()) "" else " (${metric.unit})"
            canvas.drawText(metric.label + unit, columns[0], y, body)
            canvas.drawText(metric.format(s.min), columns[1], y, body)
            canvas.drawText(metric.format(s.mean), columns[2], y, body)
            canvas.drawText(metric.format(s.max), columns[3], y, body)
            canvas.drawText(s.count.toString(), columns[4], y, body)
            y += 15f
        }
        y += 14f
    }

    private fun charts() {
        val charted = CHART_METRICS.filter { it in metrics && (stats.stats[it]?.count ?: 0) > 1 }
        if (charted.isEmpty()) return
        ensure(40f + CHART_HEIGHT)
        canvas.drawText("Time series", MARGIN, y, heading)
        y += 16f
        for (metric in charted) {
            ensure(CHART_HEIGHT + 34f)
            chart(metric)
        }
    }

    private fun chart(metric: Metric) {
        val s = stats.stats.getValue(metric)
        val series = stats.series(metric)
        val unit = if (metric.unit.isEmpty()) "" else " ${metric.unit}"
        canvas.drawText(metric.label, MARGIN, y, body.apply { typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) })
        body.typeface = Typeface.SANS_SERIF
        val range = "min ${metric.format(s.min)} · mean ${metric.format(s.mean)} · max ${metric.format(s.max)}$unit"
        canvas.drawText(range, WIDTH - MARGIN - small.measureText(range), y, small)
        y += 8f

        val left = MARGIN
        val right = WIDTH - MARGIN
        val top = y
        val bottom = y + CHART_HEIGHT
        canvas.drawRect(left, top, right, bottom, line)
        val span = (s.max - s.min).takeIf { it > 0 } ?: 1.0
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; style = Paint.Style.STROKE; strokeWidth = 1.1f; strokeJoin = Paint.Join.ROUND
        }
        val path = Path()
        var drawing = false
        val step = if (series.size > 1) (right - left - 8f) / (series.size - 1) else 0f
        series.forEachIndexed { i, value ->
            if (value == null) {
                drawing = false
            } else {
                val px = left + 4f + i * step
                val py = bottom - 5f - ((value - s.min) / span).toFloat() * (CHART_HEIGHT - 10f)
                if (drawing) path.lineTo(px, py) else path.moveTo(px, py)
                drawing = true
            }
        }
        canvas.drawPath(path, stroke)
        y = bottom + 22f
    }

    private fun clip(text: String, paint: Paint, width: Float): String {
        if (paint.measureText(text) <= width) return text
        var end = text.length
        while (end > 1 && paint.measureText(text, 0, end) + paint.measureText("…") > width) end--
        return text.substring(0, end) + "…"
    }

    companion object {
        private const val WIDTH = 595
        private const val HEIGHT = 842
        private const val MARGIN = 40f
        private const val CHART_HEIGHT = 78f

        private val CHART_METRICS = listOf(
            Metric.RTT, Metric.JITTER, Metric.LOSS, Metric.TOTAL, Metric.DL, Metric.UL,
            Metric.RSRP, Metric.RSRQ, Metric.SINR, Metric.SS_RSRP, Metric.WIFI_RSSI, Metric.CPU,
        )

        fun formatDuration(ms: Long): String {
            val total = ms / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) String.format(Locale.US, "%dh %02dm %02ds", h, m, s)
            else if (m > 0) String.format(Locale.US, "%dm %02ds", m, s)
            else "${s}s"
        }

        fun formatInterval(ms: Long): String =
            Csv.number(ms / 1000.0) + " s"
    }
}
