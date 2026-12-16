package com.cardenaspiero255.gamehubultra.data

import android.content.Context
import com.cardenaspiero255.gamehubultra.domain.RegressionBaselineSource
import com.cardenaspiero255.gamehubultra.domain.RegressionMetric
import com.cardenaspiero255.gamehubultra.domain.RegressionReport
import com.cardenaspiero255.gamehubultra.domain.RegressionSessionMetrics
import com.cardenaspiero255.gamehubultra.domain.RegressionStatus
import com.cardenaspiero255.gamehubultra.domain.SessionCoachSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RegressionDetectorCoordinatorTest {
    private val context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPreferences() {
        context.getSharedPreferences(
            "gamehub_ultra_regression_detector",
            Context.MODE_PRIVATE
        ).edit().clear().commit()
    }

    private fun metrics(
        id: String,
        start: Long,
        packageName: String = "com.example.game",
        startupMillis: Long = 2_000L
    ) = RegressionSessionMetrics(
        sessionId = id,
        packageName = packageName,
        startedAtMillis = start,
        endedAtMillis = start + 30 * 60_000L,
        sampleCount = 20,
        startupMillis = startupMillis,
        peakThermalStatus = 2,
        initialThermalStatus = 1,
        batteryDrainPercent = 4,
        latencyMedianMillis = 40L,
        latencySampleCount = 10,
        chargingObserved = false,
        powerSaveObserved = false,
        gameVersion = "1.0",
        profileName = "BALANCED"
    )

    @Test
    fun snapshotSelectsPreferredOrLatestPackageAndBuildsReports() {
        val empty = RegressionDetectorSnapshot()
        assertNull(empty.targetPackage("com.example.game"))
        assertNull(empty.targetPackage(null))
        assertNull(empty.reportFor(null))

        val sessions = listOf(
            metrics("old", 1_000_000L, packageName = "com.other"),
            metrics("new", 5_000_000L, packageName = "com.example.game"),
            metrics("newer", 9_000_000L, packageName = "com.example.game")
        )
        val snapshot = RegressionDetectorSnapshot(
            sessions = sessions,
            dismissedFindingIds = setOf("dismissed"),
            knownGoodBaselines = mapOf("com.example.game" to "new")
        )
        // A selected package without measured sessions falls back to the latest measured package.
        assertEquals("com.example.game", snapshot.targetPackage("com.unmeasured"))
        assertEquals("com.other", snapshot.targetPackage("com.other"))
        assertEquals("com.example.game", snapshot.targetPackage(null))

        val report = assertNotNull(snapshot.reportFor("com.example.game"))
        assertEquals("com.example.game", report.packageName)
        assertEquals(RegressionBaselineSource.USER_MARKED_KNOWN_GOOD, report.baselineSource)
        assertEquals("new", report.explicitBaselineSessionId)
        assertEquals(1, report.recentSessionCount)
        assertNull(snapshot.reportFor(null))
    }

    @Test
    fun refreshReadsEmptyStoreAndRecordsCompletedMeasuredSession() {
        val store = RegressionDetectorStore(context)
        val coordinator = RegressionDetectorCoordinator(store)
        val initial = coordinator.refresh(null, emptyMap())
        assertTrue(initial.sessions.isEmpty())
        assertTrue(initial.dismissedFindingIds.isEmpty())
        assertTrue(initial.knownGoodBaselines.isEmpty())

        val startedAt = 1_000_000L
        val completed = SessionCoachStoredSession(
            sessionId = "coach-1",
            packageName = "com.example.game",
            startedAtMillis = startedAt,
            endedAtMillis = startedAt + 30 * 60_000L,
            samples = listOf(
                snapshot(startedAt + 2_000L, battery = 80, thermal = 2, latency = 40L),
                snapshot(startedAt + 30_000L, battery = 78, thermal = 2, latency = 42L),
                snapshot(startedAt + 60_000L, battery = 76, thermal = 2, latency = 44L)
            ),
            preSessionMessage = null,
            latestObservation = null,
            gameVersion = "1.0"
        )
        val refreshed = coordinator.refresh(completed, mapOf("coach-1" to "X4"))
        val recorded = refreshed.sessions.single()
        assertEquals("coach-1", recorded.sessionId)
        assertEquals("X4", recorded.profileName)
        assertEquals(2_000L, recorded.startupMillis)
        assertEquals(4, recorded.batteryDrainPercent)

        // Re-reading the same completed session stays idempotent and refreshes measured metadata.
        val again = coordinator.refresh(completed, mapOf("coach-1" to "BALANCED"))
        assertEquals(1, again.sessions.size)
        assertEquals("BALANCED", again.sessions.single().profileName)

        val invalid = completed.copy(endedAtMillis = null)
        val withoutNew = coordinator.refresh(invalid, emptyMap())
        assertEquals(1, withoutNew.sessions.size)
    }

    @Test
    fun refreshAsyncReturnsPersistedSnapshot() = runBlocking {
        val store = RegressionDetectorStore(context)
        store.recordSession(metrics("s1", 1_000_000L))
        val coordinator = RegressionDetectorCoordinator(store)
        val snapshot = coordinator.refreshAsync(null, emptyMap())
        assertEquals(listOf("s1"), snapshot.sessions.map { it.sessionId })
    }

    @Test
    fun coordinatorMutatesBaselinesDismissalsAndRestores() {
        val store = RegressionDetectorStore(context)
        val coordinator = RegressionDetectorCoordinator(store)
        store.recordSession(metrics("b1", 1_000_000L))
        store.recordSession(metrics("b2", 2_000_000L))
        store.recordSession(metrics("r1", 3_000_000L, startupMillis = 5_000L))
        store.recordSession(metrics("r2", 4_000_000L, startupMillis = 6_000L))

        val snapshot = coordinator.refresh(null, emptyMap())
        val report = assertNotNull(snapshot.reportFor("com.example.game"))
        assertEquals(RegressionStatus.FINDINGS, report.status)
        val findingId = report.findings.single { it.metric == RegressionMetric.STARTUP }.id

        assertTrue(coordinator.dismissFinding(findingId))
        assertFalse(coordinator.dismissFinding(findingId))
        assertEquals(setOf(findingId), coordinator.refresh(null, emptyMap()).dismissedFindingIds)
        assertTrue(coordinator.restoreDismissedFindings())
        assertTrue(coordinator.refresh(null, emptyMap()).dismissedFindingIds.isEmpty())

        assertFalse(coordinator.markLatestAsBaseline(null))
        assertFalse(coordinator.clearBaseline(null))
        assertFalse(coordinator.clearBaseline(RegressionReport(
            packageName = "com.example.game",
            status = RegressionStatus.CLEAR,
            baselineSource = null,
            baselineSessionCount = 0,
            recentSessionCount = 0,
            measuredSessionCount = 0,
            latestSessionId = null,
            explicitBaselineSessionId = null,
            findings = emptyList(),
            dismissedFindingsCount = 0
        )))
        assertFalse(coordinator.clearBaseline(report.copy(latestSessionId = null)))

        assertTrue(coordinator.markLatestAsBaseline(report))
        val afterBaseline = assertNotNull(coordinator.refresh(null, emptyMap()).reportFor("com.example.game"))
        assertEquals(RegressionBaselineSource.USER_MARKED_KNOWN_GOOD, afterBaseline.baselineSource)
        assertEquals("r2", afterBaseline.explicitBaselineSessionId)
        assertEquals(RegressionStatus.INSUFFICIENT_DATA, afterBaseline.status)

        assertTrue(coordinator.clearBaseline(afterBaseline))
        assertFalse(coordinator.clearBaseline(afterBaseline))
        val afterClear = assertNotNull(coordinator.refresh(null, emptyMap()).reportFor("com.example.game"))
        assertEquals(RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS, afterClear.baselineSource)

        assertTrue(coordinator.setKnownGoodBaseline("com.example.game", "b1"))
        assertTrue(coordinator.clearKnownGoodBaseline("com.example.game"))
    }

    @Test
    fun actionRunnerExecutesOffMainActionBeforeNotifyingUpdate() {
        val store = RegressionDetectorStore(context)
        store.recordSession(metrics("s1", 1_000_000L))
        val coordinator = RegressionDetectorCoordinator(store)
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Unconfined)
        var updates = 0
        var executed = false
        val runner = RegressionDetectorActionRunner(scope, coordinator) { updates += 1 }

        runner.run { target ->
            executed = true
            target.dismissFinding("finding-1")
        }
        runBlocking { job.children.toList().forEach { it.join() } }

        assertTrue(executed)
        assertEquals(1, updates)
        assertTrue(coordinator.refresh(null, emptyMap()).dismissedFindingIds.contains("finding-1"))
    }

    private fun snapshot(
        timestamp: Long,
        battery: Int,
        thermal: Int,
        latency: Long
    ) = SessionCoachSnapshot(
        timestampMillis = timestamp,
        batteryPercent = battery,
        thermalStatus = thermal,
        thermalHeadroom = null,
        refreshRateHz = null,
        latencyMs = latency,
        memoryUsedPercent = null,
        batteryCharging = false,
        powerSaveMode = false
    )
}
