package com.controlx.server

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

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

interface CommandStore {
    fun insert(record: CommandRecord)
}

interface AppInventoryStore {
    fun replace(deviceId: String, apps: List<AppInventoryRecord>)
}

class InMemoryDeviceAuthRepository(
    private val defaultDailyQuota: Int = 250,
    private val maxPerMinute: Int = 30,
) : AuthStore {
    private data class StoredDevice(
        val deviceId: String,
        val tokenHash: String,
        val dailyQuota: Int,
        val isBlocked: Boolean = false,
    )

    private val random = SecureRandom()
    private val devicesById = ConcurrentHashMap<String, StoredDevice>()
    private val deviceIdByHash = ConcurrentHashMap<String, String>()
    private val aiTimestampsByDevice = ConcurrentHashMap<String, MutableList<Long>>()

    override fun ensureSchema() = Unit

    override fun registerNewDevice(
        deviceId: String,
        appVersion: String?,
        deviceModel: String?,
    ): RegisteredDeviceResult? {
        val cleanId = deviceId.trim().take(128)
        require(cleanId.isNotEmpty()) { "deviceId is required" }
        val rawToken = generateToken()
        val tokenHash = DeviceAuthRepository.sha256Hex(rawToken)
        val record = StoredDevice(cleanId, tokenHash, defaultDailyQuota)
        if (devicesById.putIfAbsent(cleanId, record) != null) {
            return null
        }
        deviceIdByHash[tokenHash] = cleanId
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
        val registeredId = deviceIdByHash[tokenHash]
            ?: return AuthDecision.Unauthorized("Unknown device token.")
        val stored = devicesById[registeredId]
            ?: return AuthDecision.Unauthorized("Unknown device token.")
        if (stored.isBlocked) {
            return AuthDecision.Unauthorized("Device access has been suspended.")
        }
        if (!claimedDeviceId.isNullOrBlank() && claimedDeviceId.trim() != registeredId) {
            return AuthDecision.Unauthorized("Device identity mismatch.")
        }
        return AuthDecision.AuthorizedDevice(registeredId)
    }

    override fun checkAiQuota(deviceId: String): QuotaDecision {
        val cleanId = deviceId.take(128)
        val dailyLimit = devicesById[cleanId]?.dailyQuota ?: defaultDailyQuota
        val now = System.currentTimeMillis()
        val timestamps = aiTimestampsByDevice.computeIfAbsent(cleanId) { CopyOnWriteArrayList() }
        synchronized(timestamps) {
            timestamps.removeAll { it < now - 86_400_000L }
            val minuteCount = timestamps.count { it >= now - 60_000L }
            if (minuteCount >= maxPerMinute) {
                return QuotaDecision.Exceeded("Rate limit reached. Wait a moment and retry.")
            }
            if (timestamps.size >= dailyLimit) {
                return QuotaDecision.Exceeded("Daily AI request limit reached for this device.")
            }
        }
        return QuotaDecision.Allowed
    }

    override fun logAiUsage(
        deviceId: String,
        endpoint: String,
        model: String,
        promptChars: Int,
        latencyMs: Long?,
        status: String,
    ) {
        val cleanId = deviceId.take(128)
        val timestamps = aiTimestampsByDevice.computeIfAbsent(cleanId) { CopyOnWriteArrayList() }
        synchronized(timestamps) {
            timestamps.add(System.currentTimeMillis())
        }
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

class InMemoryCommandRepository : CommandStore {
    private val records = CopyOnWriteArrayList<CommandRecord>()

    override fun insert(record: CommandRecord) {
        if (records.size >= 500) {
            records.removeAt(0)
        }
        records.add(record)
    }
}

class InMemoryAppInventoryRepository : AppInventoryStore {
    private val inventory = ConcurrentHashMap<String, List<AppInventoryRecord>>()

    override fun replace(deviceId: String, apps: List<AppInventoryRecord>) {
        inventory[deviceId.take(128)] = apps.toList()
    }
}
