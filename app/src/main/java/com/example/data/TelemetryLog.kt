package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "telemetry_logs")
data class TelemetryLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val connectionType: String,
    
    // Signal
    val snr: Double?,
    val sinr: Double?,
    val rsrp: Double?,
    val rsrq: Double?,
    val ssRsrp: Double?,
    val ssRsrq: Double?,
    val ssSinr: Double?,
    val cqi: Int?,
    val asu: Int?,
    val scs: String?, // Subcarrier Spacing (e.g., "15 kHz", "30 kHz", "N/A")
    
    // Latency
    val ping: Double?,
    val jitter: Double?,
    val medianRtt: Double?,
    val rtt95: Double?,
    val owd: Double?,
    val probedIp: String? = null,
    
    // Throughput
    val dlSpeed: Double?, // in Mbps
    val ulSpeed: Double?, // in Mbps
    val throughput: Double?, // in Mbps (Total aggregate rate DL + UL)
    
    // Hardware Info
    val batteryLevel: Int?,
    val batteryTemp: Double?, // in °C
    val ipAddress: String?,
    val ramTotal: Long?, // in MB
    val ramUsed: Long?,  // in MB
    val storageTotal: Long?, // in MB
    val storageUsed: Long?,   // in MB
    
    // Additional Telemetry
    val rssi: Double?,
    val networkOperator: String?,
    val ratType: String?,
    val isSa: Boolean?,
    val bandNumber: String?,
    val frequency: Double?, // in MHz
    val bandwidth: Double?, // in MHz
    val bwp: String?,
    val cpuUtil: Double?, // in %
    val gpuUtil: Double?  // in %
) : Serializable
