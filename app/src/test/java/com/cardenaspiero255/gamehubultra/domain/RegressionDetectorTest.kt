package com.cardenaspiero255.gamehubultra.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegressionDetectorTest {
    private val game = "com.example.game"
    private val thirtyMinutes = 30 * 60_000L

    private fun at(day: Int): Long = 1_000_000L + day * 86_400_000L

    private fun session(
        id: String,
        day: Int,
        packageName: String = game,
        durationMillis: Long = thirtyMinutes,
        sampleCount: Int = 40,
        startupMillis: Long? = 2_000L,
        peakThermalStatus: Int? = 2,
        initialThermalStatus: Int? = 1,
        batteryDrainPercent: Int? = 4,
        latencyMedianMillis: Long? = 40L,
        latencySampleCount: Int = 10,
        chargingObserved: Boolean = false,
        powerSaveObserved: Boolean = false,
        gameVersion: String? = "1.0",
        profileName: String? = "BALANCED"
    ): RegressionSessionMetrics {
        val start = at(day)
        return RegressionSessionMetrics(
            sessionId = id,
            packageName = packageName,
            startedAtMillis = start,
            endedAtMillis = start + durationMillis,
            sampleCount = sampleCount,
            startupMillis = startupMillis,
            peakThermalStatus = peakThermalStatus,
            initialThermalStatus = initialThermalStatus,
            batteryDrainPercent = batteryDrainPercent,
            latencyMedianMillis = latencyMedianMillis,
            latencySampleCount = latencySampleCount,
            chargingObserved = chargingObserved,
            powerSaveObserved = powerSaveObserved,
            gameVersion = gameVersion,
            profileName = profileName
        )
    }

    @Test
    fun emptyOrInsufficientDataNeverInventsFindings() {
        val empty = RegressionDetector.evaluatePackage(emptyList(), "  ")
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, empty.status)
        assertTrue(empty.packageName.isEmpty())
        assertEquals(0, empty.measuredSessionCount)
        assertNull(empty.latestSessionId)
        assertTrue(empty.findings.isEmpty())

        val invalid = listOf(
            session("blank-id", 1).copy(sessionId = " "),
            session("blank-package", 2).copy(packageName = " "),
            session("negative-start", 3).copy(startedAtMillis = -1L),
            session("reversed", 4).copy(endedAtMillis = at(4) - 1L),
            session("no-samples", 5).copy(sampleCount = 0),
            session("other-game", 6, packageName = "com.other")
        )
        val onlyInvalid = RegressionDetector.evaluatePackage(invalid, game)
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, onlyInvalid.status)
        assertEquals(0, onlyInvalid.measuredSessionCount)

        val twoSessions = RegressionDetector.evaluatePackage(
            listOf(session("a", 1), session("b", 2)), game
        )
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, twoSessions.status)
        assertEquals(2, twoSessions.measuredSessionCount)
        assertEquals(0, twoSessions.baselineSessionCount)
        assertEquals(2, twoSessions.recentSessionCount)
        assertNull(twoSessions.baselineSource)

        val threeSessions = RegressionDetector.evaluatePackage(
            listOf(session("a", 1), session("b", 2), session("c", 3)), game
        )
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, threeSessions.status)
        assertEquals(1, threeSessions.baselineSessionCount)
        assertEquals(2, threeSessions.recentSessionCount)
        assertEquals(RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS, threeSessions.baselineSource)
        assertTrue(threeSessions.findings.isEmpty())
    }

    @Test
    fun sessionsWithoutComparableMetricsRemainInsufficient() {
        val noMetrics = (1..4).map { day ->
            session(
                id = "s$day",
                day = day,
                startupMillis = null,
                peakThermalStatus = null,
                initialThermalStatus = null,
                batteryDrainPercent = null,
                latencyMedianMillis = null,
                latencySampleCount = 0
            )
        }
        val report = RegressionDetector.evaluatePackage(noMetrics, game)
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, report.status)
        assertEquals(2, report.baselineSessionCount)
        assertEquals(2, report.recentSessionCount)
        assertTrue(report.findings.isEmpty())

        val weakLatency = (1..4).map { day ->
            session(id = "s$day", day = day, latencyMedianMillis = 200L, latencySampleCount = 2)
                .copy(
                    startupMillis = null,
                    peakThermalStatus = null,
                    batteryDrainPercent = null
                )
        }
        val weakReport = RegressionDetector.evaluatePackage(weakLatency, game)
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, weakReport.status)
        assertTrue(weakReport.findings.isEmpty())
    }

    @Test
    fun flagsMeaningfulStartupRegressionAgainstAutomaticOlderBaseline() {
        val report = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L),
                session("b2", 2, startupMillis = 2_000L),
                session("r1", 3, startupMillis = 5_000L),
                session("r2", 4, startupMillis = 6_000L)
            ),
            game
        )
        assertEquals(RegressionStatus.FINDINGS, report.status)
        assertEquals(RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS, report.baselineSource)
        assertEquals(2, report.baselineSessionCount)
        assertEquals(2, report.recentSessionCount)
        assertEquals(4, report.measuredSessionCount)
        assertEquals("r2", report.latestSessionId)
        assertNull(report.explicitBaselineSessionId)

        val finding = report.findings.single { it.metric == RegressionMetric.STARTUP }
        assertEquals(2_000.0, finding.baselineMedian)
        assertEquals(5_500.0, finding.recentMedian)
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, finding.attribution)
        assertEquals(2, finding.baselineSessionCount)
        assertEquals(2, finding.recentSessionCount)
        assertEquals(listOf("b1", "b2"), finding.baselineSessionIds)
        assertEquals(listOf("r1", "r2"), finding.recentSessionIds)
        assertEquals(80, finding.baselineSampleCount)
        assertEquals(80, finding.recentSampleCount)
        assertEquals(listOf("BALANCED"), finding.baselineProfileNames)
        assertEquals(listOf("BALANCED"), finding.recentProfileNames)
        assertFalse(finding.profileChanged)
        assertFalse(finding.gameVersionChanged)
        assertTrue(finding.externalFactors.isEmpty())
        assertNotNull(finding.id)

        val repeated = RegressionDetector.evaluatePackage(
            listOf(
                session("r2", 4, startupMillis = 6_000L),
                session("b1", 1, startupMillis = 2_000L),
                session("r1", 3, startupMillis = 5_000L),
                session("b2", 2, startupMillis = 2_000L)
            ),
            game
        )
        assertEquals(finding.id, repeated.findings.single().id)
    }

    @Test
    fun startupThresholdUsesAbsoluteAndRelativeMinimum() {
        val belowAbsolute = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L),
                session("b2", 2, startupMillis = 2_000L),
                session("r1", 3, startupMillis = 3_500L),
                session("r2", 4, startupMillis = 3_500L)
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, belowAbsolute.status)
        assertTrue(belowAbsolute.findings.isEmpty())

        val atAbsolute = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L),
                session("b2", 2, startupMillis = 2_000L),
                session("r1", 3, startupMillis = 4_000L),
                session("r2", 4, startupMillis = 4_000L)
            ),
            game
        )
        assertEquals(RegressionMetric.STARTUP, atAbsolute.findings.single().metric)

        val relativeThreshold = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 10_000L),
                session("b2", 2, startupMillis = 10_000L),
                session("r1", 3, startupMillis = 12_500L),
                session("r2", 4, startupMillis = 12_500L)
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, relativeThreshold.status)

        val atRelative = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 10_000L),
                session("b2", 2, startupMillis = 10_000L),
                session("r1", 3, startupMillis = 13_000L),
                session("r2", 4, startupMillis = 13_000L)
            ),
            game
        )
        assertEquals(RegressionMetric.STARTUP, atRelative.findings.single().metric)
    }

    @Test
    fun flagsThermalBatteryAndLatencyRegressionsWithDurationNormalization() {
        val report = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1),
                session("b2", 2),
                session(
                    "r1", 3,
                    peakThermalStatus = 3,
                    batteryDrainPercent = 10,
                    latencyMedianMillis = 100L
                ),
                session(
                    "r2", 4,
                    peakThermalStatus = 3,
                    batteryDrainPercent = 10,
                    latencyMedianMillis = 100L
                )
            ),
            game
        )
        assertEquals(RegressionStatus.FINDINGS, report.status)
        assertEquals(
            listOf(RegressionMetric.THERMAL, RegressionMetric.BATTERY, RegressionMetric.LATENCY),
            report.findings.map { it.metric }
        )
        val thermal = report.findings.first { it.metric == RegressionMetric.THERMAL }
        assertEquals(2.0, thermal.baselineMedian)
        assertEquals(3.0, thermal.recentMedian)
        val battery = report.findings.first { it.metric == RegressionMetric.BATTERY }
        assertEquals(8.0, battery.baselineMedian)
        assertEquals(20.0, battery.recentMedian)
        val latency = report.findings.first { it.metric == RegressionMetric.LATENCY }
        assertEquals(40.0, latency.baselineMedian)
        assertEquals(100.0, latency.recentMedian)

        val sameDrainLongerSession = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, batteryDrainPercent = 4, durationMillis = thirtyMinutes),
                session("b2", 2, batteryDrainPercent = 4, durationMillis = thirtyMinutes),
                session("r1", 3, batteryDrainPercent = 8, durationMillis = 60 * 60_000L),
                session("r2", 4, batteryDrainPercent = 8, durationMillis = 60 * 60_000L)
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, sameDrainLongerSession.status)

        val belowThresholds = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1),
                session("b2", 2),
                session(
                    "r1", 3,
                    peakThermalStatus = 2,
                    batteryDrainPercent = 5,
                    latencyMedianMillis = 60L
                ),
                session(
                    "r2", 4,
                    peakThermalStatus = 2,
                    batteryDrainPercent = 5,
                    latencyMedianMillis = 60L
                )
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, belowThresholds.status)
        assertTrue(belowThresholds.findings.isEmpty())
    }

    @Test
    fun thermalRegressionUsesMedianOfRecentSessions() {
        val mixed = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, peakThermalStatus = 2),
                session("b2", 2, peakThermalStatus = 2),
                session("r1", 3, peakThermalStatus = 2),
                session("r2", 4, peakThermalStatus = 3)
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, mixed.status)

        val consistent = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, peakThermalStatus = 2),
                session("b2", 2, peakThermalStatus = 2),
                session("r1", 3, peakThermalStatus = 3),
                session("r2", 4, peakThermalStatus = 3)
            ),
            game
        )
        assertEquals(RegressionMetric.THERMAL, consistent.findings.single().metric)
    }

    @Test
    fun shortOrChargingSessionsAreNotComparedForBatteryDrain() {
        val report = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, batteryDrainPercent = 4),
                session("b2", 2, batteryDrainPercent = 4),
                session(
                    "short", 3,
                    durationMillis = 4 * 60_000L,
                    batteryDrainPercent = 5
                ),
                session(
                    "charging", 4,
                    batteryDrainPercent = 9,
                    chargingObserved = true
                )
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, report.status)
        assertTrue(report.findings.none { it.metric == RegressionMetric.BATTERY })
    }

    @Test
    fun externalConditionsSwitchAttributionToUncertain() {
        fun reportWithRecent(
            charging: Boolean = false,
            powerSave: Boolean = false,
            initialThermal: Int? = 1,
            peakThermal: Int = 2,
            version: String = "1.0"
        ): RegressionReport = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1),
                session("b2", 2),
                session(
                    "r1", 3,
                    latencyMedianMillis = 100L,
                    chargingObserved = charging,
                    powerSaveObserved = powerSave,
                    initialThermalStatus = initialThermal,
                    peakThermalStatus = peakThermal,
                    gameVersion = version
                ),
                session(
                    "r2", 4,
                    latencyMedianMillis = 100L,
                    chargingObserved = charging,
                    powerSaveObserved = powerSave,
                    initialThermalStatus = initialThermal,
                    peakThermalStatus = peakThermal,
                    gameVersion = version
                )
            ),
            game
        )

        val charging = reportWithRecent(charging = true).findings.single { it.metric == RegressionMetric.LATENCY }
        assertEquals(RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS, charging.attribution)
        assertEquals(listOf(RegressionExternalFactor.CHARGING_OBSERVED), charging.externalFactors)

        val powerSave = reportWithRecent(powerSave = true).findings.single { it.metric == RegressionMetric.LATENCY }
        assertEquals(RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS, powerSave.attribution)
        assertEquals(listOf(RegressionExternalFactor.POWER_SAVE_OBSERVED), powerSave.externalFactors)

        val hotterStart = reportWithRecent(initialThermal = 2).findings.single { it.metric == RegressionMetric.LATENCY }
        assertEquals(RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS, hotterStart.attribution)
        assertEquals(listOf(RegressionExternalFactor.HIGHER_START_THERMAL), hotterStart.externalFactors)

        val gameUpdate = reportWithRecent(version = "1.1").findings.single { it.metric == RegressionMetric.LATENCY }
        assertEquals(RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS, gameUpdate.attribution)
        assertEquals(listOf(RegressionExternalFactor.GAME_VERSION_CHANGED), gameUpdate.externalFactors)
        assertTrue(gameUpdate.gameVersionChanged)
        assertEquals(listOf("1.0"), gameUpdate.baselineVersions)
        assertEquals(listOf("1.1"), gameUpdate.recentVersions)

        val clean = reportWithRecent().findings.single { it.metric == RegressionMetric.LATENCY }
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, clean.attribution)
        assertTrue(clean.externalFactors.isEmpty())
        assertFalse(clean.gameVersionChanged)

        val missingStartThermal = reportWithRecent(initialThermal = null)
            .findings.single { it.metric == RegressionMetric.LATENCY }
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, missingStartThermal.attribution)
        assertTrue(missingStartThermal.externalFactors.isEmpty())
    }

    @Test
    fun missingProfileOrVersionMetadataStaysUnlinkedWithoutInventingChanges() {
        val baselineProfileOnly = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L, profileName = "BALANCED", gameVersion = null),
                session("b2", 2, startupMillis = 2_000L, profileName = "BALANCED", gameVersion = " "),
                session("r1", 3, startupMillis = 5_000L, profileName = null, gameVersion = "1.1"),
                session("r2", 4, startupMillis = 5_000L, profileName = " ", gameVersion = null)
            ),
            game
        )
        val baselineProfileFinding = baselineProfileOnly.findings.single {
            it.metric == RegressionMetric.STARTUP
        }
        assertEquals(listOf("BALANCED"), baselineProfileFinding.baselineProfileNames)
        assertTrue(baselineProfileFinding.recentProfileNames.isEmpty())
        assertFalse(baselineProfileFinding.profileChanged)
        assertTrue(baselineProfileFinding.baselineVersions.isEmpty())
        assertEquals(listOf("1.1"), baselineProfileFinding.recentVersions)
        assertFalse(baselineProfileFinding.gameVersionChanged)
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, baselineProfileFinding.attribution)

        val recentProfileOnly = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L, profileName = null, gameVersion = "1.0"),
                session("b2", 2, startupMillis = 2_000L, profileName = null, gameVersion = "1.0"),
                session("r1", 3, startupMillis = 5_000L, profileName = "X4", gameVersion = null),
                session("r2", 4, startupMillis = 5_000L, profileName = "X4", gameVersion = " ")
            ),
            game
        )
        val recentProfileFinding = recentProfileOnly.findings.single {
            it.metric == RegressionMetric.STARTUP
        }
        assertTrue(recentProfileFinding.baselineProfileNames.isEmpty())
        assertEquals(listOf("X4"), recentProfileFinding.recentProfileNames)
        assertFalse(recentProfileFinding.profileChanged)
        assertEquals(listOf("1.0"), recentProfileFinding.baselineVersions)
        assertTrue(recentProfileFinding.recentVersions.isEmpty())
        assertFalse(recentProfileFinding.gameVersionChanged)
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, recentProfileFinding.attribution)
    }

    @Test
    fun externalFactorsOnlyComeFromContributingRecentSessions() {
        val report = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1),
                session("b2", 2),
                session("rCharging", 3, latencyMedianMillis = null, latencySampleCount = 0, chargingObserved = true),
                session("rClean", 4, latencyMedianMillis = 100L)
            ),
            game
        )
        val latency = report.findings.single { it.metric == RegressionMetric.LATENCY }
        // The charging session has no valid latency samples, so it must not mark the latency finding uncertain.
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, latency.attribution)
        assertTrue(latency.externalFactors.isEmpty())
        assertEquals(listOf("rClean"), latency.recentSessionIds)
        assertEquals(100.0, latency.recentMedian)
        assertEquals(1, latency.recentSessionCount)
    }

    @Test
    fun profileChangeIsLinkedButStillAppSide() {
        val report = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L, profileName = "BALANCED"),
                session("b2", 2, startupMillis = 2_000L, profileName = "BALANCED"),
                session("r1", 3, startupMillis = 5_000L, profileName = "X4"),
                session("r2", 4, startupMillis = 5_000L, profileName = "BALANCED")
            ),
            game
        )
        val finding = report.findings.single { it.metric == RegressionMetric.STARTUP }
        assertTrue(finding.profileChanged)
        assertEquals(listOf("BALANCED"), finding.baselineProfileNames)
        assertEquals(listOf("BALANCED", "X4"), finding.recentProfileNames)
        assertEquals(RegressionAttribution.LIKELY_APP_REGRESSION, finding.attribution)
    }

    @Test
    fun explicitKnownGoodBaselineComparesOnlyLaterSessions() {
        val sessions = listOf(
            session("old", 1, startupMillis = 9_000L),
            session("known-good", 2, startupMillis = 2_000L),
            session("r1", 3, startupMillis = 5_000L),
            session("r2", 4, startupMillis = 6_000L)
        )
        val report = RegressionDetector.evaluatePackage(
            sessions = sessions,
            packageName = game,
            explicitBaselineSessionId = "known-good"
        )
        assertEquals(RegressionBaselineSource.USER_MARKED_KNOWN_GOOD, report.baselineSource)
        assertEquals("known-good", report.explicitBaselineSessionId)
        assertEquals(1, report.baselineSessionCount)
        assertEquals(2, report.recentSessionCount)
        val finding = report.findings.single { it.metric == RegressionMetric.STARTUP }
        assertEquals(2_000.0, finding.baselineMedian)
        assertEquals(5_500.0, finding.recentMedian)
        assertEquals(listOf("known-good"), finding.baselineSessionIds)
        assertEquals(listOf("r1", "r2"), finding.recentSessionIds)

        val latestAsBaseline = RegressionDetector.evaluatePackage(
            sessions = sessions,
            packageName = game,
            explicitBaselineSessionId = " r2 "
        )
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, latestAsBaseline.status)
        assertEquals("r2", latestAsBaseline.explicitBaselineSessionId)
        assertEquals(1, latestAsBaseline.baselineSessionCount)
        assertEquals(0, latestAsBaseline.recentSessionCount)
        assertEquals(4, latestAsBaseline.measuredSessionCount)

        val missingExplicit = RegressionDetector.evaluatePackage(
            sessions = sessions,
            packageName = game,
            explicitBaselineSessionId = "missing"
        )
        assertEquals(RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS, missingExplicit.baselineSource)
        assertNull(missingExplicit.explicitBaselineSessionId)
        assertEquals(2, missingExplicit.baselineSessionCount)
        assertEquals(2, missingExplicit.recentSessionCount)
        // Automatic baseline uses the two oldest sessions (9 s and 2 s -> median 5.5 s) against the recent 5.5 s.
        assertEquals(RegressionStatus.CLEAR, missingExplicit.status)
        assertTrue(missingExplicit.findings.isEmpty())
    }

    @Test
    fun dismissalHidesFindingUntilNewEvidenceChangesItsId() {
        val baseline = listOf(
            session("b1", 1, startupMillis = 2_000L),
            session("b2", 2, startupMillis = 2_000L),
            session("r1", 3, startupMillis = 5_000L),
            session("r2", 4, startupMillis = 6_000L)
        )
        val initial = RegressionDetector.evaluatePackage(baseline, game)
        val finding = initial.findings.single { it.metric == RegressionMetric.STARTUP }
        assertEquals(RegressionStatus.FINDINGS, initial.status)
        assertEquals(0, initial.dismissedFindingsCount)

        val dismissed = RegressionDetector.evaluatePackage(
            sessions = baseline,
            packageName = game,
            dismissedFindingIds = setOf(finding.id)
        )
        assertEquals(RegressionStatus.CLEAR, dismissed.status)
        assertTrue(dismissed.findings.isEmpty())
        assertEquals(1, dismissed.dismissedFindingsCount)

        val unrelatedDismissal = RegressionDetector.evaluatePackage(
            sessions = baseline,
            packageName = game,
            dismissedFindingIds = setOf("other-id")
        )
        assertEquals(RegressionStatus.FINDINGS, unrelatedDismissal.status)
        assertEquals(1, unrelatedDismissal.findings.size)
        assertEquals(0, unrelatedDismissal.dismissedFindingsCount)

        val withNewSession = baseline + session("r3", 5, startupMillis = 6_500L)
        val afterNewEvidence = RegressionDetector.evaluatePackage(withNewSession, game)
        val newFinding = afterNewEvidence.findings.single { it.metric == RegressionMetric.STARTUP }
        assertNotEquals(finding.id, newFinding.id)
        assertEquals(listOf("r2", "r3"), newFinding.recentSessionIds)
        assertEquals(0, afterNewEvidence.dismissedFindingsCount)
    }

    @Test
    fun onlyLatestTwoRecentSessionsAreCheckedAndDuplicatesCollapse() {
        val report = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L),
                session("b2", 2, startupMillis = 2_000L),
                session("old-spike", 3, startupMillis = 9_000L),
                session("r1", 4, startupMillis = 2_100L),
                session("r2", 5, startupMillis = 2_100L)
            ),
            game
        )
        assertEquals(RegressionStatus.CLEAR, report.status)
        assertEquals(3, report.baselineSessionCount)
        assertEquals(2, report.recentSessionCount)
        assertTrue(report.findings.isEmpty())

        val older = session("dup", 3, startupMillis = 9_000L)
        val newer = older.copy(
            endedAtMillis = older.endedAtMillis + 1_000L,
            startupMillis = 2_200L
        )
        val duplicates = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 2_000L),
                session("b2", 2, startupMillis = 2_000L),
                older,
                newer,
                session("r1", 4, startupMillis = 2_200L)
            ),
            game
        )
        // The newer copy of "dup" (2.2 s) wins; keeping the older copy (9 s) would have flagged a regression.
        assertEquals(RegressionStatus.CLEAR, duplicates.status)
        assertEquals(4, duplicates.measuredSessionCount)
        assertEquals(2, duplicates.baselineSessionCount)
        assertEquals(2, duplicates.recentSessionCount)
        assertEquals("r1", duplicates.latestSessionId)
        assertTrue(duplicates.findings.isEmpty())
    }

    @Test
    fun oddAndEvenMediansAreComputedFromContributingValues() {
        val oddBaseline = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 1_000L),
                session("b2", 2, startupMillis = 2_000L),
                session("b3", 3, startupMillis = 6_000L),
                session("r1", 4, startupMillis = 5_000L),
                session("r2", 5, startupMillis = 6_000L)
            ),
            game
        )
        val oddFinding = oddBaseline.findings.single { it.metric == RegressionMetric.STARTUP }
        // Three baseline values (1 s, 2 s, 6 s) -> median 2 s; recent window 5 s and 6 s -> median 5.5 s.
        assertEquals(2_000.0, oddFinding.baselineMedian)
        assertEquals(5_500.0, oddFinding.recentMedian)
        assertEquals(3, oddFinding.baselineSessionCount)
        assertEquals(2, oddFinding.recentSessionCount)

        val evenBaseline = RegressionDetector.evaluatePackage(
            listOf(
                session("b1", 1, startupMillis = 1_000L),
                session("b2", 2, startupMillis = 2_000L),
                session("b3", 3, startupMillis = 3_000L),
                session("b4", 4, startupMillis = 6_000L),
                session("r1", 5, startupMillis = 5_000L),
                session("r2", 6, startupMillis = 6_000L)
            ),
            game
        )
        val evenFinding = evenBaseline.findings.single { it.metric == RegressionMetric.STARTUP }
        // Four baseline values (1 s, 2 s, 3 s, 6 s) -> median (2 s + 3 s) / 2 = 2.5 s.
        assertEquals(2_500.0, evenFinding.baselineMedian)
        assertEquals(5_500.0, evenFinding.recentMedian)
        assertEquals(4, evenFinding.baselineSessionCount)
        assertEquals(2, evenFinding.recentSessionCount)
    }
}
