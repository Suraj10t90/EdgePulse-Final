package io.edgepulse.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {
    fun elapsed(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun duration(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    fun interval(ms: Long): String =
        if (ms % 1000 == 0L) "${ms / 1000} s" else String.format(Locale.US, "%.2f", ms / 1000.0).trimEnd('0') + " s"

    fun dateTime(epochMs: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(epochMs))
    fun clock(epochMs: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))

    /** Coarse "time since" label, e.g. "just now", "5 min ago", "3 days ago". */
    fun ago(epochMs: Long, now: Long = System.currentTimeMillis()): String {
        val minutes = ((now - epochMs) / 60_000).coerceAtLeast(0)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 24 * 60 -> (minutes / 60).let { if (it == 1L) "1 hour ago" else "$it hours ago" }
            else -> (minutes / (24 * 60)).let { if (it == 1L) "1 day ago" else "$it days ago" }
        }
    }

    fun samples(count: Int): String = if (count == 1) "1 sample" else "$count samples"
}
