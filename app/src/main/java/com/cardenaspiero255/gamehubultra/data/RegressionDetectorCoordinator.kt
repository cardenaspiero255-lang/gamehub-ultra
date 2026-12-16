package com.cardenaspiero255.gamehubultra.data

import com.cardenaspiero255.gamehubultra.domain.RegressionDetector
import com.cardenaspiero255.gamehubultra.domain.RegressionReport
import com.cardenaspiero255.gamehubultra.domain.RegressionSessionMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * CAR-63: immutable view of the regression store consumed by the app shell.
 * All session maths stays in the pure domain detector.
 */
data class RegressionDetectorSnapshot(
    val sessions: List<RegressionSessionMetrics> = emptyList(),
    val dismissedFindingIds: Set<String> = emptySet(),
    val knownGoodBaselines: Map<String, String> = emptyMap()
) {
    fun targetPackage(selectedGamePackage: String?): String? =
        selectedGamePackage?.takeIf { pkg -> sessions.any { it.packageName == pkg } }
            ?: sessions.maxByOrNull { it.endedAtMillis }?.packageName

    fun reportFor(packageName: String?): RegressionReport? = packageName?.let { pkg ->
        RegressionDetector.evaluatePackage(
            sessions = sessions,
            packageName = pkg,
            dismissedFindingIds = dismissedFindingIds,
            explicitBaselineSessionId = knownGoodBaselines[pkg]
        )
    }
}

/**
 * Coordinates measured session ingestion and user decisions (baseline selection
 * and false-positive dismissal) on top of [RegressionDetectorStore].
 */
class RegressionDetectorCoordinator(
    private val store: RegressionDetectorStore
) {
    fun refresh(
        completedSession: SessionCoachStoredSession?,
        profileNameBySessionId: Map<String, String>
    ): RegressionDetectorSnapshot {
        if (completedSession != null) {
            RegressionSessionExtractor.fromStoredSession(
                completedSession,
                profileName = profileNameBySessionId[completedSession.sessionId]
            )?.let(store::recordSession)
        }
        return RegressionDetectorSnapshot(
            sessions = store.readSessions(),
            dismissedFindingIds = store.readDismissedFindingIds(),
            knownGoodBaselines = store.readKnownGoodBaselines()
        )
    }

    suspend fun refreshAsync(
        completedSession: SessionCoachStoredSession?,
        profileNameBySessionId: Map<String, String>
    ): RegressionDetectorSnapshot = withContext(Dispatchers.IO) {
        refresh(completedSession, profileNameBySessionId)
    }

    fun dismissFinding(findingId: String): Boolean = store.dismissFinding(findingId)

    fun setKnownGoodBaseline(packageName: String, sessionId: String): Boolean =
        store.setKnownGoodBaseline(packageName, sessionId)

    fun clearKnownGoodBaseline(packageName: String): Boolean =
        store.clearKnownGoodBaseline(packageName)

    fun markLatestAsBaseline(report: RegressionReport?): Boolean {
        val latestSessionId = report?.latestSessionId ?: return false
        return store.setKnownGoodBaseline(report.packageName, latestSessionId)
    }

    fun clearBaseline(report: RegressionReport?): Boolean {
        if (report == null) return false
        return store.clearKnownGoodBaseline(report.packageName)
    }

    fun restoreDismissedFindings(): Boolean = store.restoreDismissedFindings()
}

/**
 * Runs store mutations off the main thread and notifies the UI only after the
 * mutation completed.
 */
class RegressionDetectorActionRunner(
    private val scope: CoroutineScope,
    private val coordinator: RegressionDetectorCoordinator,
    private val onUpdated: () -> Unit
) {
    fun run(action: (RegressionDetectorCoordinator) -> Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) { action(coordinator) }
            onUpdated()
        }
    }
}
