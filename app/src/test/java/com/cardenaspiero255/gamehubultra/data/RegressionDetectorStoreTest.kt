package com.cardenaspiero255.gamehubultra.data

import android.content.Context
import com.cardenaspiero255.gamehubultra.domain.RegressionSessionMetrics
import com.cardenaspiero255.gamehubultra.domain.SessionCoachSnapshot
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
class RegressionDetectorStoreTest {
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
        start: Long = 10_000L,
        packageName: String = "com.example.game"
    ) = RegressionSessionMetrics(
        sessionId = id,
        packageName = packageName,
        startedAtMillis = start,
        endedAtMillis = start + 30 * 60_000L,
        sampleCount = 40,
        startupMillis = 1_200L,
        peakThermalStatus = 3,
        initialThermalStatus = 1,
        batteryDrainPercent = 4,
        latencyMedianMillis = 42L,
        latencySampleCount = 12,
        chargingObserved = false,
        powerSaveObserved = false,
        gameVersion = "1.0",
        profileName = "BALANCED"
    )

    @Test
    fun metricsCodecRoundTripsSpecialCharactersAndEmptyText() {
        val special = metrics("id|with|pipes\nnewline").copy(
            packageName = "com.example.ñandú",
            gameVersion = "v 1.2.3 (beta)|x",
            profileName = "FRAME_INTERPOLATION"
        )
        assertEquals(
            special,
            RegressionSessionMetricsCodec.decode(RegressionSessionMetricsCodec.encode(special))
        )

        val minimal = metrics("min").copy(
            startupMillis = null,
            peakThermalStatus = null,
            initialThermalStatus = null,
            batteryDrainPercent = null,
            latencyMedianMillis = null,
            latencySampleCount = 0,
            chargingObserved = true,
            powerSaveObserved = true,
            gameVersion = null,
            profileName = null
        )
        assertEquals(
            minimal,
            RegressionSessionMetricsCodec.decode(RegressionSessionMetricsCodec.encode(minimal))
        )
    }

    @Test
    fun metricsCodecRejectsMalformedOrOutOfRangeRows() {
        val encoded = RegressionSessionMetricsCodec.encode(metrics("valid"))
        val fields = encoded.split("|")
        fun replaced(index: Int, value: String): String =
            fields.toMutableList().also { it[index] = value }.joinToString("|")
        assertNull(RegressionSessionMetricsCodec.decode(""))
        assertNull(RegressionSessionMetricsCodec.decode("only|two"))
        assertNull(RegressionSessionMetricsCodec.decode(encoded + "|extra"))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(0, "!!!")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(1, "!!!")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(0, "")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(1, "")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(2, "abc")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(2, "-1")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(3, "1")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(4, "0")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(10, "-1")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(10, "x")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(11, "maybe")))
        assertNull(RegressionSessionMetricsCodec.decode(replaced(12, "nope")))

        // Out-of-range optional values are sanitized to absent instead of trusted.
        val sanitized = assertNotNull(
            RegressionSessionMetricsCodec.decode(
                fields.toMutableList().also {
                    it[5] = "-2"
                    it[6] = "9"
                    it[7] = "x"
                    it[8] = "101"
                    it[9] = "-2"
                }.joinToString("|")
            )
        )
        assertNull(sanitized.startupMillis)
        assertNull(sanitized.peakThermalStatus)
        assertNull(sanitized.initialThermalStatus)
        assertNull(sanitized.batteryDrainPercent)
        assertNull(sanitized.latencyMedianMillis)
    }

    @Test
    fun extractorBuildsMeasuredMetricsFromStoredSamples() {
        val startedAt = 1_000_000L
        val stored = SessionCoachStoredSession(
            sessionId = "session-1",
            packageName = " com.example.game ",
            startedAtMillis = startedAt,
            endedAtMillis = startedAt + 30 * 60_000L,
            samples = listOf(
                snapshot(startedAt + 2_500L, battery = 80, thermal = 2, latency = 90L, charging = false, powerSave = true),
                // Outside the session window; must be ignored.
                snapshot(startedAt - 5_000L, battery = 5, thermal = 7, latency = 5_000L, charging = true),
                snapshot(startedAt + 60_000L, battery = 78, thermal = 4, latency = 30L, charging = false),
                snapshot(startedAt + 120_000L, battery = 75, thermal = 3, latency = 120L, charging = false),
                snapshot(startedAt + 200_000L, battery = 72, thermal = 3, latency = 60L, charging = false),
                // Invalid latency is excluded from the median but kept for the session sample count.
                snapshot(startedAt + 250_000L, battery = null, thermal = 99, latency = -4L, charging = null)
            ),
            preSessionMessage = null,
            latestObservation = null,
            gameVersion = " 2.1 ",
            latestThermalPredictionObservation = null
        )

        val extracted = RegressionSessionExtractor.fromStoredSession(
            stored,
            profileName = " X4 "
        )
        assertNotNull(extracted)
        assertEquals("session-1", extracted.sessionId)
        assertEquals("com.example.game", extracted.packageName)
        assertEquals(startedAt, extracted.startedAtMillis)
        assertEquals(startedAt + 30 * 60_000L, extracted.endedAtMillis)
        assertEquals(5, extracted.sampleCount)
        assertEquals(2_500L, extracted.startupMillis)
        assertEquals(4, extracted.peakThermalStatus)
        assertEquals(2, extracted.initialThermalStatus)
        assertEquals(8, extracted.batteryDrainPercent)
        assertEquals(75L, extracted.latencyMedianMillis)
        assertEquals(4, extracted.latencySampleCount)
        assertFalse(extracted.chargingObserved)
        assertTrue(extracted.powerSaveObserved)
        assertEquals("2.1", extracted.gameVersion)
        assertEquals("X4", extracted.profileName)
        assertTrue(extracted.isUsable())

        val withoutProfile = RegressionSessionExtractor.fromStoredSession(stored, profileName = "  ")
        assertEquals(null, withoutProfile?.profileName)
    }

    @Test
    fun extractorReturnsNullForIncompleteOrInvalidSessions() {
        val start = 50_000L
        val sample = snapshot(start + 500L, battery = 90, thermal = 2, latency = 40L)
        val base = SessionCoachStoredSession(
            sessionId = "s",
            packageName = "com.example.game",
            startedAtMillis = start,
            endedAtMillis = start + 100_000L,
            samples = listOf(sample),
            preSessionMessage = null,
            latestObservation = null
        )
        assertNull(RegressionSessionExtractor.fromStoredSession(base.copy(sessionId = " ")))
        assertNull(RegressionSessionExtractor.fromStoredSession(base.copy(packageName = " ")))
        assertNull(RegressionSessionExtractor.fromStoredSession(base.copy(startedAtMillis = -1L)))
        assertNull(RegressionSessionExtractor.fromStoredSession(base.copy(endedAtMillis = null)))
        assertNull(RegressionSessionExtractor.fromStoredSession(base.copy(endedAtMillis = start - 1L)))
        assertNull(RegressionSessionExtractor.fromStoredSession(base.copy(samples = emptyList())))
        assertNull(
            RegressionSessionExtractor.fromStoredSession(
                base.copy(samples = listOf(sample.copy(timestampMillis = start + 200_000L)))
            )
        )
    }

    @Test
    fun extractorLeavesOptionalMetricsEmptyWhenEvidenceIsInsufficient() {
        val start = 10_000L
        val stored = SessionCoachStoredSession(
            sessionId = "sparse",
            packageName = "com.example.game",
            startedAtMillis = start,
            endedAtMillis = start + 60_000L,
            samples = listOf(
                snapshot(start - 1_000L, battery = 90, thermal = 2, latency = 20L),
                snapshot(start + 2_000L, battery = 90, thermal = 2, latency = 20L, charging = true),
                snapshot(start + 30_000L, battery = 85, thermal = 2, latency = 25L, charging = true),
                // Only two valid latency samples -> no honest median.
                snapshot(start + 40_000L, battery = null, thermal = null, latency = null)
            ),
            preSessionMessage = null,
            latestObservation = null
        )
        val extracted = RegressionSessionExtractor.fromStoredSession(stored)
        assertNotNull(extracted)
        assertEquals(3, extracted.sampleCount)
        assertEquals(2_000L, extracted.startupMillis)
        assertEquals(2, extracted.peakThermalStatus)
        assertNull(extracted.batteryDrainPercent)
        assertNull(extracted.latencyMedianMillis)
        assertEquals(2, extracted.latencySampleCount)
        // First in-window latency belongs to a charging sample; only latency count matters here.
        assertTrue(extracted.chargingObserved)

        // No charging: the first and last valid battery values define the drain.
        val drain = RegressionSessionExtractor.fromStoredSession(
            stored.copy(
                samples = listOf(
                    snapshot(start + 1_000L, battery = 91, thermal = 2, latency = 20L),
                    snapshot(start + 2_000L, battery = 80, thermal = 2, latency = 25L),
                    snapshot(start + 3_000L, battery = 70, thermal = 2, latency = 30L)
                )
            )
        )
        assertEquals(21, drain?.batteryDrainPercent)
        // Even latency count averages the two middle values.
        assertEquals(25L, drain?.latencyMedianMillis)
        assertEquals(3, drain?.latencySampleCount)
    }

    @Test
    fun extractorRejectsBatteryIncreaseWhenNotMarkedCharging() {
        val start = 10_000L
        val stored = SessionCoachStoredSession(
            sessionId = "charge-hidden",
            packageName = "com.example.game",
            startedAtMillis = start,
            endedAtMillis = start + 5 * 60_000L,
            samples = listOf(
                snapshot(start + 1_000L, battery = 70, thermal = 2, latency = 20L),
                snapshot(start + 2_000L, battery = 75, thermal = 2, latency = 25L),
                snapshot(start + 3_000L, battery = 80, thermal = 2, latency = 30L)
            ),
            preSessionMessage = null,
            latestObservation = null
        )
        val extracted = RegressionSessionExtractor.fromStoredSession(stored)
        assertNotNull(extracted)
        assertNull(extracted.batteryDrainPercent)
        assertFalse(extracted.chargingObserved)
    }

    @Test
    fun storeRecordsUpdatesAndBoundsSessions() {
        val store = RegressionDetectorStore(context, maxSessions = 3)
        assertFalse(store.recordSession(metrics("bad").copy(sessionId = " ")))
        assertFalse(store.recordSession(metrics("bad").copy(sampleCount = 0)))

        assertTrue(store.recordSession(metrics("s3", start = 300_000L)))
        assertTrue(store.recordSession(metrics("s1", start = 100_000L)))
        assertTrue(store.recordSession(metrics("s2", start = 200_000L)))
        assertEquals(listOf("s1", "s2", "s3"), store.readSessions().map { it.sessionId })

        // Re-recording the same session updates it and preserves previously known metadata.
        assertTrue(
            store.recordSession(
                metrics("s3", start = 300_000L).copy(
                    profileName = null,
                    gameVersion = null,
                    startupMillis = 2_500L
                )
            )
        )
        val updated = store.readSessions().single { it.sessionId == "s3" }
        assertEquals("BALANCED", updated.profileName)
        assertEquals("1.0", updated.gameVersion)
        assertEquals(2_500L, updated.startupMillis)
        assertEquals(3, store.readSessions().size)

        assertTrue(store.recordSession(metrics("s4", start = 400_000L)))
        assertEquals(listOf("s2", "s3", "s4"), store.readSessions().map { it.sessionId })
    }

    @Test
    fun storeClampsMaximumSessionLimit() {
        val low = RegressionDetectorStore(context, maxSessions = 0)
        assertTrue(low.recordSession(metrics("one")))
        assertTrue(low.recordSession(metrics("two", start = 20_000L)))
        assertEquals(1, low.readSessions().size)

        val high = RegressionDetectorStore(context, maxSessions = 10_000)
        (1..140).forEach { index ->
            assertTrue(high.recordSession(metrics("s$index", start = index * 1_000_000L)))
        }
        val stored = high.readSessions()
        assertEquals(128, stored.size)
        assertEquals("s140", stored.last().sessionId)
        assertEquals("s13", stored.first().sessionId)
    }

    @Test
    fun storePersistsKnownGoodBaselinesOnlyForRecordedSessions() {
        val store = RegressionDetectorStore(context)
        assertFalse(store.setKnownGoodBaseline(" ", "s1"))
        assertFalse(store.setKnownGoodBaseline("com.example.game", " "))
        assertFalse(store.setKnownGoodBaseline("com.example.game", "missing"))

        store.recordSession(metrics("s1", packageName = "com.example.game"))
        store.recordSession(metrics("other", packageName = "com.other"))
        assertFalse(store.setKnownGoodBaseline("com.example.game", "other"))
        assertTrue(store.setKnownGoodBaseline(" com.example.game ", " s1 "))
        assertEquals(mapOf("com.example.game" to "s1"), store.readKnownGoodBaselines())

        assertTrue(store.setKnownGoodBaseline("com.other", "other"))
        assertEquals(
            mapOf("com.example.game" to "s1", "com.other" to "other"),
            store.readKnownGoodBaselines()
        )
        assertFalse(store.clearKnownGoodBaseline(" "))
        assertFalse(store.clearKnownGoodBaseline("com.unknown"))
        assertTrue(store.clearKnownGoodBaseline("com.example.game"))
        assertEquals(mapOf("com.other" to "other"), store.readKnownGoodBaselines())
    }

    @Test
    fun storeDismissesAndRestoresFindings() {
        val store = RegressionDetectorStore(context)
        assertFalse(store.dismissFinding(" "))
        assertFalse(store.restoreDismissedFindings())
        assertTrue(store.dismissFinding("finding-1"))
        assertFalse(store.dismissFinding("finding-1"))
        assertTrue(store.dismissFinding(" finding-2 "))
        assertEquals(setOf("finding-1", "finding-2"), store.readDismissedFindingIds())
        assertTrue(store.restoreDismissedFindings())
        assertTrue(store.readDismissedFindingIds().isEmpty())
    }

    @Test
    fun storeIgnoresCorruptedPersistenceAndReloadsCleanly() {
        val prefs = context.getSharedPreferences(
            "gamehub_ultra_regression_detector",
            Context.MODE_PRIVATE
        )
        val validRow = RegressionSessionMetricsCodec.encode(metrics("good"))
        val baseline = java.util.Base64.getEncoder().encodeToString("com.example.game".toByteArray()) +
            "|" +
            java.util.Base64.getEncoder().encodeToString("good".toByteArray())
        prefs.edit()
            .putString("sessions_v1", "garbage\n\n$validRow\nbad|row")
            .putString(
                "known_good_baselines_v1",
                "$baseline\ninvalid\n!!!|!!!\n" +
                    java.util.Base64.getEncoder().encodeToString(" ".toByteArray()) + "|" +
                    java.util.Base64.getEncoder().encodeToString("x".toByteArray())
            )
            .commit()

        val store = RegressionDetectorStore(context)
        assertEquals(listOf("good"), store.readSessions().map { it.sessionId })
        assertEquals(mapOf("com.example.game" to "good"), store.readKnownGoodBaselines())
        assertTrue(store.readDismissedFindingIds().isEmpty())
    }

    private fun snapshot(
        timestamp: Long,
        battery: Int?,
        thermal: Int?,
        latency: Long?,
        charging: Boolean? = false,
        powerSave: Boolean? = false
    ) = SessionCoachSnapshot(
        timestampMillis = timestamp,
        batteryPercent = battery,
        thermalStatus = thermal,
        thermalHeadroom = null,
        refreshRateHz = null,
        latencyMs = latency,
        memoryUsedPercent = null,
        batteryCharging = charging,
        powerSaveMode = powerSave
    )
}
