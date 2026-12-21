package io.edgepulse.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import io.edgepulse.model.Transport
import java.net.Inet4Address
import java.net.Inet6Address

data class LinkSnapshot(
    val transport: Transport = Transport.NONE,
    val ipAddress: String? = null,
    val validated: Boolean = false,
    val interfaceName: String? = null,
)

data class WifiSnapshot(
    val ssid: String? = null,
    val rssi: Double? = null,
    val frequencyMhz: Double? = null,
    val txLinkMbps: Double? = null,
    val rxLinkMbps: Double? = null,
    val standard: String? = null,
)

/** Describes the network Android is currently routing traffic over. */
class LinkCollector(context: Context) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi: WifiManager? = context.applicationContext.getSystemService(WifiManager::class.java)

    fun link(): LinkSnapshot {
        val network = connectivity.activeNetwork ?: return LinkSnapshot()
        val caps = connectivity.getNetworkCapabilities(network) ?: return LinkSnapshot()
        val props = connectivity.getLinkProperties(network)
        val iface = props?.interfaceName
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> Transport.VPN
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_USB) -> Transport.USB
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                if (iface != null && (iface.startsWith("rndis") || iface.startsWith("usb"))) Transport.USB else Transport.ETHERNET
            else -> Transport.OTHER
        }
        val addresses = props?.linkAddresses.orEmpty().map { it.address }.filter { !it.isLoopbackAddress }
        val address = addresses.firstOrNull { it is Inet4Address }
            ?: addresses.firstOrNull { it is Inet6Address && !it.isLinkLocalAddress }
        return LinkSnapshot(
            transport = transport,
            ipAddress = address?.hostAddress?.substringBefore('%'),
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            interfaceName = iface,
        )
    }

    /** Wi-Fi association details, or null when the device is not connected to an access point. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun wifi(): WifiSnapshot? {
        val manager = wifi ?: return null
        // WifiManager.connectionInfo is deprecated, but it remains the only synchronous source that
        // includes the SSID; the NetworkCapabilities copy is redacted outside a callback.
        val info = try {
            manager.connectionInfo
        } catch (e: SecurityException) {
            null
        } ?: return null
        if (info.networkId == -1 && info.rssi <= -127) return null
        val rssi = info.rssi.takeIf { it in -110..-10 } ?: return null
        val ssid = info.ssid
            ?.takeIf { it.isNotEmpty() && it != WifiManager.UNKNOWN_SSID && it != "0x" }
            ?.removeSurrounding("\"")
        val standard = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (info.wifiStandard) {
                ScanResult.WIFI_STANDARD_LEGACY -> "802.11a/b/g"
                ScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4"
                ScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5"
                ScanResult.WIFI_STANDARD_11AX -> "Wi-Fi 6"
                WIFI_STANDARD_11BE -> "Wi-Fi 7"
                else -> null
            }
        } else null
        return WifiSnapshot(
            ssid = ssid,
            rssi = rssi.toDouble(),
            frequencyMhz = info.frequency.takeIf { it > 0 }?.toDouble(),
            txLinkMbps = info.linkSpeed.takeIf { it > 0 }?.toDouble(),
            rxLinkMbps = info.rxLinkSpeedMbps.takeIf { it > 0 }?.toDouble(),
            standard = standard,
        )
    }

    companion object {
        private const val WIFI_STANDARD_11BE = 8

        fun wifiBand(frequencyMhz: Double?): String? = when {
            frequencyMhz == null -> null
            frequencyMhz < 2500 -> "2.4 GHz"
            frequencyMhz < 5925 -> "5 GHz"
            frequencyMhz < 7200 -> "6 GHz"
            else -> "60 GHz"
        }
    }
}
