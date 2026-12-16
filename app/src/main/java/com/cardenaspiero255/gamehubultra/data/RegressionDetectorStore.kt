package com.cardenaspiero255.gamehubultra.data

import android.content.Context
import com.cardenaspiero255.gamehubultra.domain.RegressionDetector
import com.cardenaspiero255.gamehubultra.domain.RegressionSessionMetrics
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * CAR-63: builds measured regression inputs from already persisted Session
 * Coach samples. Missing or invalid samples never produce invented metrics.
 */
internal object RegressionSessionExtractor {
    private const val MAX_REASONABLE_LATENCY_MILLIS = 60_000L

    fun fromStoredSession(
        session: SessionCoachStoredSession,
        profileName: String? = null
    ): RegressionSessionMetrics? {
        val sessionId = session.sessionId.trim()
        val packageName = session.packageName.trim()
        val startedAt = session.startedAtMillis
        val endedAt = session.endedAtMillis ?: return null
        if (sessionId.isEmpty() || packageName.isEmpty()) return null
        if (startedAt < 0L || endedAt < startedAt) return null

        val samples = session.samples
            .filter { it.timestampMillis in startedAt..endedAt }
            .sortedBy { it.timestampMillis }
        if (samples.isEmpty()) return null

        val startupMillis = (samples.first().timestampMillis - startedAt).coerceAtLeast(0L)
        val thermalValues = samples.mapNotNull { snapshot ->
            snapshot.thermalStatus?.takeIf { it in 0..7 }
        }
        val initialThermalStatus = samples.firstNotNullOfOrNull { snapshot ->
            snapshot.thermalStatus?.takeIf { it in 0..7 }
        }
        val chargingObserved = samples.any { it.batteryCharging == true }
        val powerSaveObserved = samples.any { it.powerSaveMode == true }
        val batteryValues = samples.mapNotNull { snapshot ->
            snapshot.batteryPercent?.takeIf { it in 0..100 }
        }
        val batteryDrainPercent = if (!chargingObserved && batteryValues.size >= 2) {
            (batteryValues.first() - batteryValues.last()).takeIf { it >= 0 }
        } else {
            null
        }
        val latencyValues = samples.mapNotNull { snapshot ->
            snapshot.latencyMs?.takeIf { it in 0L..MAX_REASONABLE_LATENCY_MILLIS }
        }.sorted()
        val latencyMedianMillis = if (latencyValues.size >= RegressionDetector.MIN_LATENCY_SAMPLES) {
            val middle = latencyValues.size / 2
            if (latencyValues.size % 2 == 1) {
                latencyValues[middle]
            } else {
                (latencyValues[middle - 1] + latencyValues[middle]) / 2L
            }
        } else {
            null
        }

        return RegressionSessionMetrics(
            sessionId = sessionId,
            packageName = packageName,
            startedAtMillis = startedAt,
            endedAtMillis = endedAt,
            sampleCount = samples.size,
            startupMillis = startupMillis,
            peakThermalStatus = thermalValues.maxOrNull(),
            initialThermalStatus = initialThermalStatus,
            batteryDrainPercent = batteryDrainPercent,
            latencyMedianMillis = latencyMedianMillis,
            latencySampleCount = latencyValues.size,
            chargingObserved = chargingObserved,
            powerSaveObserved = powerSaveObserved,
            gameVersion = session.gameVersion?.trim()?.takeIf(String::isNotEmpty),
            profileName = profileName?.trim()?.takeIf(String::isNotEmpty)
        )
    }
}

internal object RegressionSessionMetricsCodec {
    private const val FIELD_COUNT = 15

    fun encode(metrics: RegressionSessionMetrics): String = listOf(
        encodeText(metrics.sessionId),
        encodeText(metrics.packageName),
        metrics.startedAtMillis.toString(),
        metrics.endedAtMillis.toString(),
        metrics.sampleCount.toString(),
        metrics.startupMillis?.toString().orEmpty(),
        metrics.peakThermalStatus?.toString().orEmpty(),
        metrics.initialThermalStatus?.toString().orEmpty(),
        metrics.batteryDrainPercent?.toString().orEmpty(),
        metrics.latencyMedianMillis?.toString().orEmpty(),
        metrics.latencySampleCount.toString(),
        metrics.chargingObserved.toString(),
        metrics.powerSaveObserved.toString(),
        encodeText(metrics.gameVersion.orEmpty()),
        encodeText(metrics.profileName.orEmpty())
    ).joinToString("|")

    fun decode(raw: String): RegressionSessionMetrics? = runCatching {
        val parts = raw.split("|")
        if (parts.size != FIELD_COUNT) return null
        val sessionId = decodeText(parts[0]) ?: return null
        val packageName = decodeText(parts[1]) ?: return null
        if (sessionId.isBlank() || packageName.isBlank()) return null
        val startedAt = parts[2].toLongOrNull() ?: return null
        val endedAt = parts[3].toLongOrNull() ?: return null
        val sampleCount = parts[4].toIntOrNull() ?: return null
        if (startedAt < 0L || endedAt < startedAt || sampleCount <= 0) return null
        val latencySampleCount = parts[10].toIntOrNull() ?: return null
        if (latencySampleCount < 0) return null

        RegressionSessionMetrics(
            sessionId = sessionId,
            packageName = packageName,
            startedAtMillis = startedAt,
            endedAtMillis = endedAt,
            sampleCount = sampleCount,
            startupMillis = parts[5].takeIf(String::isNotEmpty)
                ?.toLongOrNull()
                ?.takeIf { it >= 0L },
            peakThermalStatus = parts[6].takeIf(String::isNotEmpty)
                ?.toIntOrNull()
                ?.takeIf { it in 0..7 },
            initialThermalStatus = parts[7].takeIf(String::isNotEmpty)
                ?.toIntOrNull()
                ?.takeIf { it in 0..7 },
            batteryDrainPercent = parts[8].takeIf(String::isNotEmpty)
                ?.toIntOrNull()
                ?.takeIf { it in 0..100 },
            latencyMedianMillis = parts[9].takeIf(String::isNotEmpty)
                ?.toLongOrNull()
                ?.takeIf { it >= 0L },
            latencySampleCount = latencySampleCount,
            chargingObserved = parts[11].toBooleanStrictOrNull() ?: return null,
            powerSaveObserved = parts[12].toBooleanStrictOrNull() ?: return null,
            gameVersion = decodeText(parts[13])?.takeIf(String::isNotBlank),
            profileName = decodeText(parts[14])?.takeIf(String::isNotBlank)
        )
    }.getOrNull()

    private fun encodeText(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeText(value: String): String? = runCatching {
        String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)
    }.getOrNull()
}

/**
 * Local bounded store for measured regression inputs, user-marked known-good
 * baselines and dismissed false positives.
 */
class RegressionDetectorStore(
    context: Context,
    private val maxSessions: Int = DEFAULT_MAX_SESSIONS
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun recordSession(metrics: RegressionSessionMetrics): Boolean {
        if (!metrics.isUsable()) return false
        val existing = readSessions()
        val previous = existing.firstOrNull { it.sessionId == metrics.sessionId }
        val merged = metrics.copy(
            profileName = metrics.profileName ?: previous?.profileName,
            gameVersion = metrics.gameVersion ?: previous?.gameVersion
        )
        val updated = (existing.filterNot { it.sessionId == metrics.sessionId } + merged)
            .sortedWith(
                compareBy<RegressionSessionMetrics> { it.startedAtMillis }
                    .thenBy { it.endedAtMillis }
                    .thenBy { it.sessionId }
            )
            .takeLast(maxSessions.coerceIn(1, ABSOLUTE_MAX_SESSIONS))
        preferences.edit()
            .putString(
                SESSIONS_KEY,
                updated.joinToString("\n", transform = RegressionSessionMetricsCodec::encode)
            )
            .apply()
        return true
    }

    fun readSessions(): List<RegressionSessionMetrics> =
        preferences.getString(SESSIONS_KEY, null)
            .orEmpty()
            .lineSequence()
            .filter(String::isNotBlank)
            .mapNotNull(RegressionSessionMetricsCodec::decode)
            .toList()

    @Synchronized
    fun setKnownGoodBaseline(packageName: String, sessionId: String): Boolean {
        val cleanPackage = packageName.trim()
        val cleanSession = sessionId.trim()
        if (cleanPackage.isEmpty() || cleanSession.isEmpty()) return false
        val exists = readSessions().any {
            it.packageName == cleanPackage && it.sessionId == cleanSession
        }
        if (!exists) return false
        val baselines = readKnownGoodBaselines().toMutableMap()
        baselines[cleanPackage] = cleanSession
        writeKnownGoodBaselines(baselines)
        return true
    }

    @Synchronized
    fun clearKnownGoodBaseline(packageName: String): Boolean {
        val cleanPackage = packageName.trim()
        if (cleanPackage.isEmpty()) return false
        val baselines = readKnownGoodBaselines().toMutableMap()
        if (baselines.remove(cleanPackage) == null) return false
        writeKnownGoodBaselines(baselines)
        return true
    }

    fun readKnownGoodBaselines(): Map<String, String> =
        preferences.getString(BASELINES_KEY, null)
            .orEmpty()
            .lineSequence()
            .filter(String::isNotBlank)
            .mapNotNull(::decodeBaseline)
            .toMap()

    @Synchronized
    fun dismissFinding(findingId: String): Boolean {
        val cleanId = findingId.trim()
        if (cleanId.isEmpty()) return false
        val current = readDismissedFindingIds().toMutableSet()
        if (!current.add(cleanId)) return false
        preferences.edit().putStringSet(DISMISSED_KEY, current).apply()
        return true
    }

    @Synchronized
    fun restoreDismissedFindings(): Boolean {
        if (readDismissedFindingIds().isEmpty()) return false
        preferences.edit().remove(DISMISSED_KEY).apply()
        return true
    }

    fun readDismissedFindingIds(): Set<String> =
        preferences.getStringSet(DISMISSED_KEY, null)?.toSet().orEmpty()

    private fun writeKnownGoodBaselines(baselines: Map<String, String>) {
        val encoded = baselines.entries
            .sortedBy { it.key }
            .joinToString("\n") { (packageName, sessionId) ->
                encodeText(packageName) + "|" + encodeText(sessionId)
            }
        preferences.edit().putString(BASELINES_KEY, encoded).apply()
    }

    private fun decodeBaseline(raw: String): Pair<String, String>? = runCatching {
        val parts = raw.split("|")
        if (parts.size != 2) return null
        val packageName = decodeText(parts[0])?.trim().orEmpty()
        val sessionId = decodeText(parts[1])?.trim().orEmpty()
        if (packageName.isEmpty() || sessionId.isEmpty()) return null
        packageName to sessionId
    }.getOrNull()

    private fun encodeText(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeText(value: String): String? = runCatching {
        String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val PREFERENCES_NAME = "gamehub_ultra_regression_detector"
        const val SESSIONS_KEY = "sessions_v1"
        const val BASELINES_KEY = "known_good_baselines_v1"
        const val DISMISSED_KEY = "dismissed_findings_v1"
        const val DEFAULT_MAX_SESSIONS = 64
        const val ABSOLUTE_MAX_SESSIONS = 128
    }
}
