package io.edgepulse.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import java.util.concurrent.Executor
import kotlin.math.abs

data class RadioSnapshot(
    val operator: String? = null,
    val plmn: String? = null,
    val tech: String? = null,
    val nrMode: String? = null,
    val rat: String? = null,
    val rsrp: Double? = null,
    val rsrq: Double? = null,
    val sinr: Double? = null,
    val rssi: Double? = null,
    val ssRsrp: Double? = null,
    val ssRsrq: Double? = null,
    val ssSinr: Double? = null,
    val cqi: Int? = null,
    val asu: Int? = null,
    val timingAdvance: Int? = null,
    val band: String? = null,
    val arfcn: Int? = null,
    val frequencyMhz: Double? = null,
    val bandwidthMhz: Double? = null,
    val scsKhz: Int? = null,
    val pci: Int? = null,
    val tac: Int? = null,
    val cellId: Long? = null,
)

/**
 * Reads the serving cell of the default data SIM. Signal levels come from the live
 * SignalStrength object; cell identity comes from CellInfo, which Android caches, so a refresh is
 * requested every few seconds.
 */
@SuppressLint("MissingPermission")
class RadioCollector(private val context: Context) {

    private val baseManager: TelephonyManager? = context.getSystemService(TelephonyManager::class.java)
    private val directExecutor = Executor { it.run() }

    @Volatile private var cachedCells: List<CellInfo> = emptyList()
    @Volatile private var lastCellRefresh = 0L
    @Volatile private var overrideNetworkType = 0
    @Volatile private var current: Registration? = null

    private fun manager(): TelephonyManager? {
        val base = baseManager ?: return null
        val subId = SubscriptionManager.getDefaultDataSubscriptionId()
        return if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) base.createForSubscriptionId(subId) else base
    }

    /** A live subscription to 5G display-state changes. Each engine run owns its own. */
    class Registration internal constructor(internal val manager: TelephonyManager, internal val callback: Any)

    /**
     * Subscribes to display-state changes, which is how Android reports non-standalone NR.
     * Returns null where that is unavailable (Android 10, or no telephony).
     */
    fun start(): Registration? {
        val tm = manager() ?: return null
        return try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                            overrideNetworkType = info.overrideNetworkType
                        }
                    }
                    tm.registerTelephonyCallback(directExecutor, callback)
                    Registration(tm, callback).also { current = it }
                }
                Build.VERSION.SDK_INT == Build.VERSION_CODES.R && Permissions.hasPhoneState(context) -> {
                    @Suppress("DEPRECATION")
                    val listener = object : android.telephony.PhoneStateListener(directExecutor) {
                        @Deprecated("Deprecated in Java")
                        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                            overrideNetworkType = info.overrideNetworkType
                        }
                    }
                    @Suppress("DEPRECATION")
                    tm.listen(listener, android.telephony.PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED)
                    Registration(tm, listener).also { current = it }
                }
                else -> null
            }
        } catch (e: SecurityException) {
            null // Needs READ_PHONE_STATE on some releases; NSA detection is then unavailable.
        } catch (e: IllegalStateException) {
            null // No telephony service on this device.
        }
    }

    fun stop(registration: Registration?) {
        if (registration == null) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (registration.callback as? TelephonyCallback)?.let { registration.manager.unregisterTelephonyCallback(it) }
            } else {
                @Suppress("DEPRECATION")
                (registration.callback as? android.telephony.PhoneStateListener)?.let {
                    registration.manager.listen(it, android.telephony.PhoneStateListener.LISTEN_NONE)
                }
            }
        }
        // Only the newest subscription may clear the state; an older run stopping late must not.
        if (current === registration) {
            current = null
            overrideNetworkType = 0
        }
    }

    fun snapshot(): RadioSnapshot? {
        val tm = manager() ?: return null
        if (tm.simState != TelephonyManager.SIM_STATE_READY) return null
        return try {
            read(tm)
        } catch (e: SecurityException) {
            null
        }
    }

    private fun read(tm: TelephonyManager): RadioSnapshot {
        val hasPhone = Permissions.hasPhoneState(context)
        val hasLocation = Permissions.hasLocation(context)

        val dataType = if (hasPhone) tm.dataNetworkType else TelephonyManager.NETWORK_TYPE_UNKNOWN
        val plmn = tm.networkOperator?.takeIf { it.length >= 5 }
        val operator = tm.networkOperatorName?.takeIf { it.isNotBlank() }

        val cells = if (hasLocation) refreshCells(tm) else emptyList()
        val registered = cells.filter { it.isRegistered }
        val mine = registered.filter { plmnOf(it) == plmn }.ifEmpty { registered }

        val strengths = tm.signalStrength
        val lteSignal = strengths?.getCellSignalStrengths(CellSignalStrengthLte::class.java)?.firstOrNull()
        val nrSignal = strengths?.getCellSignalStrengths(CellSignalStrengthNr::class.java)?.firstOrNull()

        val servingNr = mine.filterIsInstance<CellInfoNr>().firstOrNull()
        val servingLte = mine.filterIsInstance<CellInfoLte>().firstOrNull()
        val standalone = dataType == TelephonyManager.NETWORK_TYPE_NR
        val nsa = !standalone && (
            overrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
                overrideNetworkType == OVERRIDE_NR_ADVANCED
            )

        var snapshot = RadioSnapshot(operator = operator, plmn = plmn)

        if (standalone || (servingNr != null && servingLte == null && dataType == TelephonyManager.NETWORK_TYPE_UNKNOWN)) {
            val signal = nrSignal ?: (servingNr?.cellSignalStrength as? CellSignalStrengthNr)
            val identity = servingNr?.cellIdentity as? CellIdentityNr
            val ssRsrp = signal?.ssRsrp.dbm(-156, -31)
            val ssRsrq = signal?.ssRsrq.dbm(-43, 20)
            val ssSinr = signal?.ssSinr.dbm(-23, 40)
            val bandNumber = identity?.let(::nrBand)
            val arfcn = identity?.nrarfcn.valid()
            snapshot = snapshot.copy(
                tech = "NR", nrMode = "SA", rat = "5G SA",
                rsrp = ssRsrp, rsrq = ssRsrq, sinr = ssSinr,
                ssRsrp = ssRsrp, ssRsrq = ssRsrq, ssSinr = ssSinr,
                asu = signal?.asuLevel.valid(0, 97),
                band = bandNumber?.let { "n$it" },
                arfcn = arfcn,
                frequencyMhz = arfcn?.let(Arfcn::nrFrequencyMhz),
                scsKhz = bandNumber?.let(Arfcn::nrTypicalScsKhz),
                pci = identity?.pci.valid(0, 1007),
                tac = identity?.tac.valid(),
                cellId = identity?.nci?.takeIf { it != Long.MAX_VALUE && it >= 0 },
            )
        } else if (servingLte != null || lteSignal != null || dataType == TelephonyManager.NETWORK_TYPE_LTE) {
            val signal = lteSignal ?: servingLte?.cellSignalStrength
            val identity = servingLte?.cellIdentity
            val earfcn = identity?.earfcn.valid()
            val bandNumber = identity?.let(::lteBand) ?: earfcn?.let(Arfcn::lteBand)
            snapshot = snapshot.copy(
                tech = "LTE",
                rat = if (nsa) "5G NSA" else "LTE",
                nrMode = if (nsa) "NSA" else null,
                rsrp = signal?.rsrp.dbm(-140, -43),
                rsrq = signal?.rsrq.dbm(-34, 3),
                sinr = signal?.rssnr?.let(::normaliseRssnr),
                rssi = signal?.rssi.dbm(-113, -51),
                cqi = signal?.cqi.valid(1, 15),
                asu = signal?.asuLevel.valid(0, 97),
                timingAdvance = signal?.timingAdvance.valid(0, 1282),
                band = bandNumber?.let { "B$it" },
                arfcn = earfcn,
                frequencyMhz = earfcn?.let(Arfcn::lteFrequencyMhz),
                bandwidthMhz = identity?.bandwidth.valid()?.let { it / 1000.0 },
                scsKhz = 15,
                pci = identity?.pci.valid(0, 503),
                tac = identity?.tac.valid(),
                cellId = identity?.ci.valid()?.toLong(),
            )
            if (nsa && nrSignal != null) {
                snapshot = snapshot.copy(
                    ssRsrp = nrSignal.ssRsrp.dbm(-156, -31),
                    ssRsrq = nrSignal.ssRsrq.dbm(-43, 20),
                    ssSinr = nrSignal.ssSinr.dbm(-23, 40),
                )
            }
        } else {
            val legacy = mine.firstOrNull()
            val (tech, dbm, asu) = when (legacy) {
                is CellInfoWcdma -> Triple("WCDMA", legacy.cellSignalStrength.dbm, legacy.cellSignalStrength.asuLevel)
                is CellInfoGsm -> Triple("GSM", legacy.cellSignalStrength.dbm, legacy.cellSignalStrength.asuLevel)
                is CellInfoTdscdma -> Triple("TD-SCDMA", legacy.cellSignalStrength.dbm, legacy.cellSignalStrength.asuLevel)
                else -> Triple(networkTypeName(dataType), null, null)
            }
            snapshot = snapshot.copy(
                tech = tech,
                rat = tech,
                rssi = dbm.dbm(-120, -25),
                asu = asu.valid(0, 97),
            )
        }

        if (snapshot.bandwidthMhz == null && hasPhone && hasLocation) {
            snapshot = snapshot.copy(bandwidthMhz = serviceBandwidthMhz(tm))
        }
        return snapshot
    }

    private fun refreshCells(tm: TelephonyManager): List<CellInfo> {
        val now = SystemClock.elapsedRealtime()
        if (cachedCells.isEmpty()) {
            cachedCells = runCatching { tm.allCellInfo }.getOrNull().orEmpty()
        }
        if (now - lastCellRefresh >= CELL_REFRESH_MS) {
            lastCellRefresh = now
            runCatching {
                tm.requestCellInfoUpdate(directExecutor, object : TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                        cachedCells = cellInfo.toList()
                    }
                })
            }
        }
        return cachedCells
    }

    /** Primary carrier bandwidth from the service state; covers NR, where CellIdentity has none. */
    private fun serviceBandwidthMhz(tm: TelephonyManager): Double? = try {
        tm.serviceState?.cellBandwidths?.firstOrNull { it > 0 }?.let { it / 1000.0 }
    } catch (e: SecurityException) {
        null
    }

    private fun lteBand(identity: CellIdentityLte): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) identity.bands.firstOrNull() else null

    private fun nrBand(identity: CellIdentityNr): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) identity.bands.firstOrNull() else null

    private fun plmnOf(cell: CellInfo): String? = when (cell) {
        is CellInfoLte -> join(cell.cellIdentity.mccString, cell.cellIdentity.mncString)
        is CellInfoNr -> (cell.cellIdentity as? CellIdentityNr)?.let { join(it.mccString, it.mncString) }
        is CellInfoWcdma -> join(cell.cellIdentity.mccString, cell.cellIdentity.mncString)
        is CellInfoGsm -> join(cell.cellIdentity.mccString, cell.cellIdentity.mncString)
        else -> null
    }

    private fun join(mcc: String?, mnc: String?) = if (mcc != null && mnc != null) mcc + mnc else null

    private fun networkTypeName(type: Int): String? = when (type) {
        TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GSM -> "GSM"
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP -> "WCDMA"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_NR -> "NR"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN"
        else -> null
    }

    companion object {
        private const val CELL_REFRESH_MS = 5_000L
        private const val OVERRIDE_NR_ADVANCED = 5 // TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED

        /** Android marks an unreported value with Int.MAX_VALUE. */
        private fun Int?.valid(min: Int = 0, max: Int = Int.MAX_VALUE - 1): Int? =
            this?.takeIf { it != CellInfo.UNAVAILABLE && it in min..max }

        private fun Int?.dbm(min: Int, max: Int): Double? = valid(min, max)?.toDouble()

        /** RSSNR is specified in dB, but some modems report tenths of a dB. */
        fun normaliseRssnr(raw: Int): Double? {
            if (raw == CellInfo.UNAVAILABLE) return null
            val db = if (abs(raw) > 50) raw / 10.0 else raw.toDouble()
            return db.takeIf { it in -20.0..40.0 }
        }
    }
}
