package com.cardenaspiero255.gamehubultra.domain

/**
 * CAR-63: local, deterministic regression detector that compares recent
 * measured sessions against a known-good baseline for the same game.
 *
 * Every value comes from persisted Session Coach samples. Android thermal
 * status levels are Android pressure levels, never Celsius temperatures.
 * When external conditions could explain a degradation, the finding is marked
 * as uncertain instead of blaming the app.
 */
enum class RegressionMetric {
    STARTUP,
    THERMAL,
    BATTERY,
    LATENCY
}

enum class RegressionAttribution {
    LIKELY_APP_REGRESSION,
    UNCERTAIN_EXTERNAL_CONDITIONS
}

enum class RegressionExternalFactor {
    CHARGING_OBSERVED,
    POWER_SAVE_OBSERVED,
    HIGHER_START_THERMAL,
    GAME_VERSION_CHANGED
}

enum class RegressionBaselineSource {
    AUTOMATIC_OLDER_SESSIONS,
    USER_MARKED_KNOWN_GOOD
}

enum class RegressionStatus {
    INSUFFICIENT_DATA,
    CLEAR,
    FINDINGS
}

/**
 * Measured summary of one completed session. Optional metrics stay null when
 * there were not enough valid samples to compute them honestly.
 */
data class RegressionSessionMetrics(
    val sessionId: String,
    val packageName: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val sampleCount: Int,
    val startupMillis: Long?,
    val peakThermalStatus: Int?,
    val initialThermalStatus: Int?,
    val batteryDrainPercent: Int?,
    val latencyMedianMillis: Long?,
    val latencySampleCount: Int,
    val chargingObserved: Boolean,
    val powerSaveObserved: Boolean,
    val gameVersion: String?,
    val profileName: String?
) {
    fun isUsable(): Boolean =
        sessionId.isNotBlank() &&
            packageName.isNotBlank() &&
            startedAtMillis >= 0L &&
            endedAtMillis >= startedAtMillis &&
            sampleCount > 0
}

/**
 * A measurable regression with links to its measured evidence, the profile
 * history involved and any external conditions that make attribution uncertain.
 */
data class RegressionFinding(
    val id: String,
    val packageName: String,
    val metric: RegressionMetric,
    val attribution: RegressionAttribution,
    val baselineMedian: Double,
    val recentMedian: Double,
    val baselineSessionCount: Int,
    val recentSessionCount: Int,
    val baselineSessionIds: List<String>,
    val recentSessionIds: List<String>,
    val baselineSampleCount: Int,
    val recentSampleCount: Int,
    val baselineProfileNames: List<String>,
    val recentProfileNames: List<String>,
    val profileChanged: Boolean,
    val gameVersionChanged: Boolean,
    val baselineVersions: List<String>,
    val recentVersions: List<String>,
    val externalFactors: List<RegressionExternalFactor>
)

data class RegressionReport(
    val packageName: String,
    val status: RegressionStatus,
    val baselineSource: RegressionBaselineSource?,
    val baselineSessionCount: Int,
    val recentSessionCount: Int,
    val measuredSessionCount: Int,
    val latestSessionId: String?,
    val explicitBaselineSessionId: String?,
    val findings: List<RegressionFinding>,
    val dismissedFindingsCount: Int
)

object RegressionDetector {
    const val MIN_BASELINE_SESSIONS = 2
    const val RECENT_SESSION_WINDOW = 2
    const val MIN_LATENCY_SAMPLES = 3
    const val MIN_BATTERY_SESSION_MILLIS = 5 * 60_000L

    const val STARTUP_ABSOLUTE_MIN_DELTA_MILLIS = 2_000.0
    const val STARTUP_RELATIVE_DELTA = 0.30
    const val THERMAL_ABSOLUTE_MIN_DELTA_LEVELS = 1.0
    const val BATTERY_ABSOLUTE_MIN_DELTA_PP_PER_HOUR = 4.0
    const val BATTERY_RELATIVE_DELTA = 0.25
    const val LATENCY_ABSOLUTE_MIN_DELTA_MILLIS = 25.0
    const val LATENCY_RELATIVE_DELTA = 0.30

    private const val MILLIS_PER_HOUR = 3_600_000.0

    fun evaluatePackage(
        sessions: List<RegressionSessionMetrics>,
        packageName: String,
        dismissedFindingIds: Set<String> = emptySet(),
        explicitBaselineSessionId: String? = null
    ): RegressionReport {
        val cleanPackage = packageName.trim()
        val valid = sessions
            .asSequence()
            .filter { it.isUsable() && it.packageName == cleanPackage }
            .sortedWith(
                compareByDescending<RegressionSessionMetrics> { it.endedAtMillis }
                    .thenByDescending { it.startedAtMillis }
                    .thenBy { it.sessionId }
            )
            .distinctBy { it.sessionId }
            .sortedWith(
                compareBy<RegressionSessionMetrics> { it.startedAtMillis }
                    .thenBy { it.endedAtMillis }
                    .thenBy { it.sessionId }
            )
            .toList()
        val latestSessionId = valid.lastOrNull()?.sessionId
        val resolvedExplicit = explicitBaselineSessionId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.takeIf { id -> valid.any { it.sessionId == id } }

        if (valid.isEmpty()) {
            return RegressionReport(
                packageName = cleanPackage,
                status = RegressionStatus.INSUFFICIENT_DATA,
                baselineSource = null,
                baselineSessionCount = 0,
                recentSessionCount = 0,
                measuredSessionCount = 0,
                latestSessionId = null,
                explicitBaselineSessionId = null,
                findings = emptyList(),
                dismissedFindingsCount = 0
            )
        }

        val source: RegressionBaselineSource
        val baselineSessions: List<RegressionSessionMetrics>
        val recentSessions: List<RegressionSessionMetrics>
        if (resolvedExplicit != null) {
            source = RegressionBaselineSource.USER_MARKED_KNOWN_GOOD
            baselineSessions = valid.filter { it.sessionId == resolvedExplicit }
            val anchorEnd = baselineSessions.maxOf { it.endedAtMillis }
            recentSessions = valid
                .filter { it.sessionId != resolvedExplicit && it.startedAtMillis >= anchorEnd }
                .takeLast(RECENT_SESSION_WINDOW)
        } else {
            source = RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS
            if (valid.size > RECENT_SESSION_WINDOW) {
                recentSessions = valid.takeLast(RECENT_SESSION_WINDOW)
                baselineSessions = valid.dropLast(RECENT_SESSION_WINDOW)
            } else {
                recentSessions = valid
                baselineSessions = emptyList()
            }
        }

        val hasEnoughBaseline = if (source == RegressionBaselineSource.USER_MARKED_KNOWN_GOOD) {
            baselineSessions.isNotEmpty()
        } else {
            baselineSessions.size >= MIN_BASELINE_SESSIONS
        }
        val hasRecent = recentSessions.isNotEmpty()
        if (!hasEnoughBaseline || !hasRecent) {
            return RegressionReport(
                packageName = cleanPackage,
                status = RegressionStatus.INSUFFICIENT_DATA,
                baselineSource = if (baselineSessions.isNotEmpty()) source else null,
                baselineSessionCount = baselineSessions.size,
                recentSessionCount = recentSessions.size,
                measuredSessionCount = valid.size,
                latestSessionId = latestSessionId,
                explicitBaselineSessionId = resolvedExplicit,
                findings = emptyList(),
                dismissedFindingsCount = 0
            )
        }

        val minBaselineValues =
            if (source == RegressionBaselineSource.USER_MARKED_KNOWN_GOOD) 1 else MIN_BASELINE_SESSIONS
        val visibleFindings = mutableListOf<RegressionFinding>()
        var dismissedCount = 0
        var comparedMetricCount = 0

        for (metric in RegressionMetric.entries) {
            val baselineContributors = baselineSessions.filter { metricValue(metric, it) != null }
            val recentContributors = recentSessions.filter { metricValue(metric, it) != null }
            val baselineValues = baselineContributors.mapNotNull { metricValue(metric, it) }
            val recentValues = recentContributors.mapNotNull { metricValue(metric, it) }
            if (baselineValues.size < minBaselineValues || recentValues.isEmpty()) continue
            comparedMetricCount += 1

            val baselineMedian = median(baselineValues)
            val recentMedian = median(recentValues)
            if (!isMeaningfulRegression(metric, baselineMedian, recentMedian)) continue

            val finding = buildFinding(
                packageName = cleanPackage,
                metric = metric,
                baselineContributors = baselineContributors,
                recentContributors = recentContributors,
                baselineMedian = baselineMedian,
                recentMedian = recentMedian
            )
            if (finding.id in dismissedFindingIds) {
                dismissedCount += 1
            } else {
                visibleFindings += finding
            }
        }

        val status = when {
            comparedMetricCount == 0 -> RegressionStatus.INSUFFICIENT_DATA
            visibleFindings.isEmpty() -> RegressionStatus.CLEAR
            else -> RegressionStatus.FINDINGS
        }
        return RegressionReport(
            packageName = cleanPackage,
            status = status,
            baselineSource = source,
            baselineSessionCount = baselineSessions.size,
            recentSessionCount = recentSessions.size,
            measuredSessionCount = valid.size,
            latestSessionId = latestSessionId,
            explicitBaselineSessionId = resolvedExplicit,
            findings = visibleFindings,
            dismissedFindingsCount = dismissedCount
        )
    }

    private fun metricValue(
        metric: RegressionMetric,
        session: RegressionSessionMetrics
    ): Double? = when (metric) {
        RegressionMetric.STARTUP -> session.startupMillis
            ?.takeIf { it >= 0L }
            ?.toDouble()

        RegressionMetric.THERMAL -> session.peakThermalStatus
            ?.takeIf { it in 0..7 }
            ?.toDouble()

        RegressionMetric.BATTERY -> batteryRatePercentPerHour(session)

        RegressionMetric.LATENCY -> session.latencyMedianMillis
            ?.takeIf { it >= 0L && session.latencySampleCount >= MIN_LATENCY_SAMPLES }
            ?.toDouble()
    }

    private fun batteryRatePercentPerHour(session: RegressionSessionMetrics): Double? {
        if (session.chargingObserved) return null
        val drain = session.batteryDrainPercent?.takeIf { it in 0..100 } ?: return null
        val durationMillis = session.endedAtMillis - session.startedAtMillis
        if (durationMillis < MIN_BATTERY_SESSION_MILLIS) return null
        return drain * MILLIS_PER_HOUR / durationMillis.toDouble()
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }

    private fun isMeaningfulRegression(
        metric: RegressionMetric,
        baselineMedian: Double,
        recentMedian: Double
    ): Boolean {
        val delta = recentMedian - baselineMedian
        return when (metric) {
            RegressionMetric.STARTUP -> delta >= maxOf(
                STARTUP_ABSOLUTE_MIN_DELTA_MILLIS,
                baselineMedian * STARTUP_RELATIVE_DELTA
            )

            RegressionMetric.THERMAL ->
                delta >= THERMAL_ABSOLUTE_MIN_DELTA_LEVELS

            RegressionMetric.BATTERY -> delta >= maxOf(
                BATTERY_ABSOLUTE_MIN_DELTA_PP_PER_HOUR,
                baselineMedian * BATTERY_RELATIVE_DELTA
            )

            RegressionMetric.LATENCY -> delta >= maxOf(
                LATENCY_ABSOLUTE_MIN_DELTA_MILLIS,
                baselineMedian * LATENCY_RELATIVE_DELTA
            )
        }
    }

    private fun buildFinding(
        packageName: String,
        metric: RegressionMetric,
        baselineContributors: List<RegressionSessionMetrics>,
        recentContributors: List<RegressionSessionMetrics>,
        baselineMedian: Double,
        recentMedian: Double
    ): RegressionFinding {
        val baselineProfiles = baselineContributors
            .mapNotNull { it.profileName?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
        val recentProfiles = recentContributors
            .mapNotNull { it.profileName?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
        val profileChanged =
            baselineProfiles.isNotEmpty() && recentProfiles.any { it !in baselineProfiles }

        val baselineVersions = baselineContributors
            .mapNotNull { it.gameVersion?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
        val recentVersions = recentContributors
            .mapNotNull { it.gameVersion?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
        val gameVersionChanged = baselineVersions.isNotEmpty() &&
            recentVersions.isNotEmpty() &&
            recentVersions.any { it !in baselineVersions }

        val externalFactors = buildList {
            if (recentContributors.any { it.chargingObserved }) {
                add(RegressionExternalFactor.CHARGING_OBSERVED)
            }
            if (recentContributors.any { it.powerSaveObserved }) {
                add(RegressionExternalFactor.POWER_SAVE_OBSERVED)
            }
            if (startedHotter(baselineContributors, recentContributors)) {
                add(RegressionExternalFactor.HIGHER_START_THERMAL)
            }
            if (gameVersionChanged) {
                add(RegressionExternalFactor.GAME_VERSION_CHANGED)
            }
        }
        val attribution = if (externalFactors.isEmpty()) {
            RegressionAttribution.LIKELY_APP_REGRESSION
        } else {
            RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS
        }

        val baselineSessionIds = baselineContributors.map { it.sessionId }
        val recentSessionIds = recentContributors.map { it.sessionId }
        val id = listOf(
            "v1",
            packageName,
            metric.name,
            baselineMedian.toString(),
            recentMedian.toString(),
            baselineSessionIds.joinToString(","),
            recentSessionIds.joinToString(","),
            externalFactors.joinToString(",") { it.name },
            profileChanged.toString(),
            gameVersionChanged.toString()
        ).joinToString("|")

        return RegressionFinding(
            id = id,
            packageName = packageName,
            metric = metric,
            attribution = attribution,
            baselineMedian = baselineMedian,
            recentMedian = recentMedian,
            baselineSessionCount = baselineContributors.size,
            recentSessionCount = recentContributors.size,
            baselineSessionIds = baselineSessionIds,
            recentSessionIds = recentSessionIds,
            baselineSampleCount = baselineContributors.sumOf { it.sampleCount },
            recentSampleCount = recentContributors.sumOf { it.sampleCount },
            baselineProfileNames = baselineProfiles,
            recentProfileNames = recentProfiles,
            profileChanged = profileChanged,
            gameVersionChanged = gameVersionChanged,
            baselineVersions = baselineVersions,
            recentVersions = recentVersions,
            externalFactors = externalFactors
        )
    }

    private fun startedHotter(
        baseline: List<RegressionSessionMetrics>,
        recent: List<RegressionSessionMetrics>
    ): Boolean {
        val baselineInitial = baseline.mapNotNull {
            it.initialThermalStatus?.takeIf { value -> value in 0..7 }
        }
        val recentInitial = recent.mapNotNull {
            it.initialThermalStatus?.takeIf { value -> value in 0..7 }
        }
        if (baselineInitial.isEmpty() || recentInitial.isEmpty()) return false
        return median(recentInitial.map { it.toDouble() }) >
            median(baselineInitial.map { it.toDouble() })
    }
}
