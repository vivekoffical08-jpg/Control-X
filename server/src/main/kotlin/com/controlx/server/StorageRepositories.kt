package com.controlx.server

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

interface CommandStore {
    fun insert(record: CommandRecord)
}

interface InventoryStore {
    fun replace(deviceId: String, apps: List<AppInventoryRecord>)
}

interface AuthStore {
    fun ensureSchema()
    fun registerNewDevice(
        deviceId: String,
        appVersion: String?,
        deviceModel: String?,
    ): RegisteredDeviceResult?
    fun authenticateBearer(
        bearerToken: String?,
        adminToken: String?,
        claimedDeviceId: String?,
    ): AuthDecision
    fun checkAiQuota(deviceId: String): QuotaDecision
    fun logAiUsage(
        deviceId: String,
        endpoint: String,
        model: String,
        promptChars: Int,
        latencyMs: Long?,
        status: String,
    )
}

/**
 * Lightweight standalone storage backed by concurrent memory + optional JSON file persistence.
 * Lets users run or cloud-deploy Control X (`Render` / `Railway` / Windows PC) with zero MySQL setup.
 */
class StandaloneStorage(
    dataDirPath: String? = null,
    private val defaultDailyQuota: Int = 150,
    private val maxPerMinute: Int = 20,
) : AuthStore, CommandStore, InventoryStore {
    private data class StoredDevice(
        val deviceId: String,
        val tokenHash: String,
        val dailyQuota: Int,
        val isBlocked: Boolean = false,
        var lastSeenAtMs: Long = System.currentTimeMillis(),
    )

    private data class PersistedSnapshot(
        val devices: List<StoredDevice> = emptyList(),
    )

    private val random = SecureRandom()
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val devicesById = ConcurrentHashMap<String, StoredDevice>()
    private val devicesByHash = ConcurrentHashMap<String, StoredDevice>()
    private val aiUsageTimestampsByDevice = ConcurrentHashMap<String, MutableList<Long>>()
    private val commandLogsByDevice = ConcurrentHashMap<String, MutableList<CommandRecord>>()
    private val inventoryByDevice = ConcurrentHashMap<String, List<AppInventoryRecord>>()
    private val storeFile: File? = dataDirPath
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { File(it, "controlx_devices.json") }
    private val fileLock = Any()

    override fun ensureSchema() {
        val file = storeFile ?: return
        synchronized(fileLock) {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.exists()) {
                    val snapshot = gson.fromJson(file.readText(Charsets.UTF_8), PersistedSnapshot::class.java)
                    snapshot?.devices.orEmpty().forEach { device ->
                        devicesById[device.deviceId] = device
                        devicesByHash[device.tokenHash] = device
                    }
                }
            }
        }
    }

    override fun registerNewDevice(
        deviceId: String,
        appVersion: String?,
        deviceModel: String?,
    ): RegisteredDeviceResult? {
        val cleanId = deviceId.trim().take(128)
        require(cleanId.isNotEmpty()) { "deviceId is required" }

        val rawToken = generateToken()
        val tokenHash = DeviceAuthRepository.sha256Hex(rawToken)
        val newRecord = StoredDevice(
            deviceId = cleanId,
            tokenHash = tokenHash,
            dailyQuota = defaultDailyQuota,
        )
        val existing = devicesById.putIfAbsent(cleanId, newRecord)
        if (existing != null) return null

        devicesByHash[tokenHash] = newRecord
        persistDevices()
        return RegisteredDeviceResult(
            deviceId = cleanId,
            deviceToken = rawToken,
            dailyQuota = defaultDailyQuota,
        )
    }

    override fun authenticateBearer(
        bearerToken: String?,
        adminToken: String?,
        claimedDeviceId: String?,
    ): AuthDecision {
        val token = bearerToken?.trim().orEmpty()
        if (token.isEmpty()) return AuthDecision.Unauthorized("Missing bearer token.")

        if (!adminToken.isNullOrBlank() && DeviceAuthRepository.constantTimeEquals(token, adminToken)) {
            val device = claimedDeviceId?.trim()?.takeIf { it.isNotEmpty() } ?: "admin"
            return AuthDecision.AuthorizedDevice(device, isAdminToken = true)
        }

        val tokenHash = DeviceAuthRepository.sha256Hex(token)
        val record = devicesByHash[tokenHash]
            ?: return AuthDecision.Unauthorized("Unknown device token.")
        if (record.isBlocked) {
            return AuthDecision.Unauthorized("Device access has been suspended.")
        }
        if (!claimedDeviceId.isNullOrBlank() && claimedDeviceId.trim() != record.deviceId) {
            return AuthDecision.Unauthorized("Device identity mismatch.")
        }
        record.lastSeenAtMs = System.currentTimeMillis()
        return AuthDecision.AuthorizedDevice(record.deviceId)
    }

    override fun checkAiQuota(deviceId: String): QuotaDecision {
        val cleanId = deviceId.take(128)
        val dailyLimit = devicesById[cleanId]?.dailyQuota ?: defaultDailyQuota
        val now = System.currentTimeMillis()
        val timestamps = aiUsageTimestampsByDevice.computeIfAbsent(cleanId) { mutableListOf() }
        synchronized(timestamps) {
            timestamps.removeAll { it < now - 86_400_000L }
            val minuteCount = timestamps.count { it >= now - 60_000L }
            if (minuteCount >= maxPerMinute) {
                return QuotaDecision.Exceeded("Rate limit reached. Wait a moment and retry.")
            }
            if (timestamps.size >= dailyLimit) {
                return QuotaDecision.Exceeded("Daily AI request limit reached for this device.")
            }
            return QuotaDecision.Allowed
        }
    }

    override fun logAiUsage(
        deviceId: String,
        endpoint: String,
        model: String,
        promptChars: Int,
        latencyMs: Long?,
        status: String,
    ) {
        val timestamps = aiUsageTimestampsByDevice.computeIfAbsent(deviceId.take(128)) { mutableListOf() }
        synchronized(timestamps) {
            timestamps += System.currentTimeMillis()
        }
    }

    override fun insert(record: CommandRecord) {
        val list = commandLogsByDevice.computeIfAbsent(record.deviceId.take(128)) { mutableListOf() }
        synchronized(list) {
            if (list.size >= 200) list.removeAt(0)
            list += record
        }
    }

    override fun replace(deviceId: String, apps: List<AppInventoryRecord>) {
        inventoryByDevice[deviceId.take(128)] = apps
    }

    private fun persistDevices() {
        val file = storeFile ?: return
        synchronized(fileLock) {
            runCatching {
                file.parentFile?.mkdirs()
                val snapshot = PersistedSnapshot(devices = devicesById.values.toList())
                file.writeText(gson.toJson(snapshot), Charsets.UTF_8)
            }
        }
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
