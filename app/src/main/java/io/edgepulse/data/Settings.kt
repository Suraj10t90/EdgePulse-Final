package io.edgepulse.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.edgepulse.model.Metric
import io.edgepulse.telemetry.ProbeConfig
import io.edgepulse.telemetry.ProbeMode
import io.edgepulse.telemetry.ProbeRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ExportFormat(val extension: String, val mimeType: String) {
    CSV("csv", "text/csv"),
    JSON("json", "application/json"),
    PDF("pdf", "application/pdf"),
}

data class FtpSettings(
    val host: String = "",
    val port: Int = 21,
    val username: String = "anonymous",
    val password: String = "",
    val remoteDir: String = "",
    val hostId: String = "",
    val sampleLimit: Int = 50,
    val autoUpload: Boolean = false,
    val autoIntervalSec: Int = 30,
) {
    val isConfigured: Boolean get() = host.isNotBlank()
}

data class HttpSettings(
    val enabled: Boolean = false,
    val port: Int = 8080,
    val requireToken: Boolean = true,
    val token: String = "",
)

data class AppSettings(
    val intervalMs: Long = 1000,
    val probe: ProbeConfig = ProbeConfig(),
    val enabledMetrics: Set<String> = DEFAULT_METRICS,
    val metricOrder: List<String> = Metric.defaultOrder,
    val templates: Map<String, Set<String>> = emptyMap(),
    val exportFormat: ExportFormat = ExportFormat.CSV,
    val autoExport: Boolean = false,
    val deviceId: String = "",
    val http: HttpSettings = HttpSettings(),
    val ftp: FtpSettings = FtpSettings(),
    val onboarded: Boolean = false,
) {
    /** Metrics shown on the dashboard, in the user's order. */
    val dashboard: List<Metric>
        get() = metricOrder.mapNotNull(Metric::fromKey).filter { it.key in enabledMetrics }

    companion object {
        val DEFAULT_METRICS: Set<String> = Metric.allKeys

        val BUILT_IN_TEMPLATES: Map<String, Set<String>> = linkedMapOf(
            "All" to Metric.allKeys,
            "Throughput" to setOf("throughput", "dl", "ul", "rtt", "wifi_link"),
            "Latency" to setOf("rtt", "jitter", "rtt_median", "rtt_p95", "owd", "loss", "probe"),
            "Radio" to setOf(
                "rsrp", "rsrq", "sinr", "rssi", "ss_rsrp", "ss_rsrq", "ss_sinr", "cqi", "band", "frequency",
                "bandwidth", "pci", "wifi_rssi",
            ),
            "Device" to setOf("cpu", "gpu", "battery", "temperature", "ram", "storage", "ip"),
        )
    }
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsStore(context: Context) {

    private val store = context.applicationContext.settingsStore
    private val cipher = SecretCipher()
    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<AppSettings> = store.data.map(::read).distinctUntilChanged()

    private fun read(p: Preferences): AppSettings {
        val defaults = AppSettings()
        val order = p[METRIC_ORDER]?.let { decode(ListSerializer(String.serializer()), it) } ?: defaults.metricOrder
        // Metrics added in a later version are appended so they are never silently missing.
        val completeOrder = (order.filter { it in Metric.allKeys } + Metric.defaultOrder).distinct()
        return AppSettings(
            intervalMs = p[INTERVAL] ?: defaults.intervalMs,
            probe = ProbeConfig(
                host = p[PROBE_HOST] ?: defaults.probe.host,
                port = p[PROBE_PORT] ?: defaults.probe.port,
                mode = enumOr(p[PROBE_MODE], defaults.probe.mode),
                timeoutMs = p[PROBE_TIMEOUT] ?: defaults.probe.timeoutMs,
                route = enumOr(p[PROBE_ROUTE], defaults.probe.route),
            ),
            enabledMetrics = p[METRICS]?.let { decode(SetSerializer(String.serializer()), it) }
                ?.filterTo(mutableSetOf()) { it in Metric.allKeys } ?: defaults.enabledMetrics,
            metricOrder = completeOrder,
            templates = p[TEMPLATES]?.let { decode(MapSerializer(String.serializer(), SetSerializer(String.serializer())), it) }
                ?: emptyMap(),
            exportFormat = enumOr(p[EXPORT_FORMAT], defaults.exportFormat),
            autoExport = p[AUTO_EXPORT] ?: false,
            deviceId = p[DEVICE_ID] ?: "",
            http = HttpSettings(
                enabled = p[HTTP_ENABLED] ?: false,
                port = p[HTTP_PORT] ?: 8080,
                requireToken = p[HTTP_REQUIRE_TOKEN] ?: true,
                token = p[HTTP_TOKEN] ?: "",
            ),
            ftp = FtpSettings(
                host = p[FTP_HOST] ?: "",
                port = p[FTP_PORT] ?: 21,
                username = p[FTP_USER] ?: "anonymous",
                password = p[FTP_PASSWORD]?.let(cipher::decrypt) ?: "",
                remoteDir = p[FTP_DIR] ?: "",
                hostId = p[FTP_HOST_ID] ?: "",
                sampleLimit = p[FTP_LIMIT] ?: 50,
                autoUpload = p[FTP_AUTO] ?: false,
                autoIntervalSec = p[FTP_AUTO_INTERVAL] ?: 30,
            ),
            onboarded = p[ONBOARDED] ?: false,
        )
    }

    /** Fills in values that must exist but have no sensible static default. */
    suspend fun initialise(defaultDeviceId: String) {
        store.edit { p ->
            if (p[DEVICE_ID].isNullOrBlank()) p[DEVICE_ID] = defaultDeviceId
            if (p[HTTP_TOKEN].isNullOrBlank()) p[HTTP_TOKEN] = newToken()
        }
    }

    suspend fun setInterval(ms: Long) = store.edit { it[INTERVAL] = ms.coerceIn(250, 60_000) }

    suspend fun setProbe(config: ProbeConfig) {
        val c = config.sanitised()
        store.edit {
            it[PROBE_HOST] = c.host
            it[PROBE_PORT] = c.port
            it[PROBE_MODE] = c.mode.name
            it[PROBE_TIMEOUT] = c.timeoutMs
            it[PROBE_ROUTE] = c.route.name
        }
    }

    suspend fun setEnabledMetrics(keys: Set<String>) =
        store.edit { it[METRICS] = json.encodeToString(SetSerializer(String.serializer()), keys) }

    suspend fun setMetricOrder(order: List<String>) =
        store.edit { it[METRIC_ORDER] = json.encodeToString(ListSerializer(String.serializer()), order) }

    suspend fun resetMetricOrder() = store.edit { it.remove(METRIC_ORDER) }

    suspend fun setTemplates(templates: Map<String, Set<String>>) = store.edit {
        it[TEMPLATES] = json.encodeToString(MapSerializer(String.serializer(), SetSerializer(String.serializer())), templates)
    }

    suspend fun setExportFormat(format: ExportFormat) = store.edit { it[EXPORT_FORMAT] = format.name }
    suspend fun setAutoExport(enabled: Boolean) = store.edit { it[AUTO_EXPORT] = enabled }
    suspend fun setOnboarded() = store.edit { it[ONBOARDED] = true }

    suspend fun setDeviceId(id: String) {
        val clean = id.trim().take(64)
        if (clean.isNotEmpty()) store.edit { it[DEVICE_ID] = clean }
    }

    suspend fun setHttp(http: HttpSettings) = store.edit {
        it[HTTP_ENABLED] = http.enabled
        it[HTTP_PORT] = http.port.coerceIn(1024, 65535)
        it[HTTP_REQUIRE_TOKEN] = http.requireToken
        if (http.token.isNotBlank()) it[HTTP_TOKEN] = http.token
    }

    suspend fun regenerateToken() = store.edit { it[HTTP_TOKEN] = newToken() }

    suspend fun setFtp(ftp: FtpSettings) = store.edit {
        it[FTP_HOST] = ftp.host.trim()
        it[FTP_PORT] = ftp.port.coerceIn(1, 65535)
        it[FTP_USER] = ftp.username.trim().ifEmpty { "anonymous" }
        it[FTP_PASSWORD] = cipher.encrypt(ftp.password)
        it[FTP_DIR] = ftp.remoteDir.trim()
        it[FTP_HOST_ID] = ftp.hostId.trim()
        it[FTP_LIMIT] = ftp.sampleLimit.coerceIn(1, 1000)
        it[FTP_AUTO] = ftp.autoUpload
        it[FTP_AUTO_INTERVAL] = ftp.autoIntervalSec.coerceIn(5, 3600)
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, text: String): T? =
        runCatching { json.decodeFromString(serializer, text) }.getOrNull()

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    companion object {
        private val INTERVAL = longPreferencesKey("interval_ms")
        private val PROBE_HOST = stringPreferencesKey("probe_host")
        private val PROBE_PORT = intPreferencesKey("probe_port")
        private val PROBE_MODE = stringPreferencesKey("probe_mode")
        private val PROBE_TIMEOUT = intPreferencesKey("probe_timeout_ms")
        private val PROBE_ROUTE = stringPreferencesKey("probe_route")
        private val METRICS = stringPreferencesKey("metrics")
        private val METRIC_ORDER = stringPreferencesKey("metric_order")
        private val TEMPLATES = stringPreferencesKey("templates")
        private val EXPORT_FORMAT = stringPreferencesKey("export_format")
        private val AUTO_EXPORT = booleanPreferencesKey("auto_export")
        private val DEVICE_ID = stringPreferencesKey("device_id")
        private val HTTP_ENABLED = booleanPreferencesKey("http_enabled")
        private val HTTP_PORT = intPreferencesKey("http_port")
        private val HTTP_REQUIRE_TOKEN = booleanPreferencesKey("http_require_token")
        private val HTTP_TOKEN = stringPreferencesKey("http_token")
        private val FTP_HOST = stringPreferencesKey("ftp_host")
        private val FTP_PORT = intPreferencesKey("ftp_port")
        private val FTP_USER = stringPreferencesKey("ftp_user")
        private val FTP_PASSWORD = stringPreferencesKey("ftp_password_enc")
        private val FTP_DIR = stringPreferencesKey("ftp_dir")
        private val FTP_HOST_ID = stringPreferencesKey("ftp_host_id")
        private val FTP_LIMIT = intPreferencesKey("ftp_limit")
        private val FTP_AUTO = booleanPreferencesKey("ftp_auto")
        private val FTP_AUTO_INTERVAL = intPreferencesKey("ftp_auto_interval_s")
        private val ONBOARDED = booleanPreferencesKey("onboarded")

        fun newToken(): String {
            val bytes = ByteArray(18).also { SecureRandom().nextBytes(it) }
            return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }
    }
}

/**
 * Encrypts small secrets with an AES-GCM key held in the Android Keystore, so the stored value is
 * useless outside this device. A value that cannot be decrypted reads back as empty.
 */
private class SecretCipher {

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
            val payload = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(payload, Base64.NO_WRAP)
        } catch (e: Exception) {
            ""
        }
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        return try {
            val payload = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, payload, 0, IV_LENGTH))
            String(cipher.doFinal(payload, IV_LENGTH, payload.size - IV_LENGTH), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "edgepulse.secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
