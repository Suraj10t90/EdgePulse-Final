package com.example.telemetry

import com.example.data.TelemetryLog
import java.util.concurrent.ConcurrentLinkedDeque

object TelemetryBuffer {
    private const val MAX_SIZE = 1000
    private val buffer = ConcurrentLinkedDeque<TelemetryLog>()

    fun append(log: TelemetryLog) {
        buffer.addLast(log)
        while (buffer.size > MAX_SIZE) {
            buffer.pollFirst()
        }
    }

    fun getLatestLogs(n: Int): List<TelemetryLog> {
        val size = buffer.size
        val count = if (n > size) size else n
        if (count <= 0) return emptyList()
        
        // Return latest count elements
        return buffer.toList().takeLast(count)
    }

    fun clear() {
        buffer.clear()
    }
}
