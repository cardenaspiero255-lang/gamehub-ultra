package com.cardenaspiero255.gamehubultra.ui.components

import com.cardenaspiero255.gamehubultra.domain.RegressionAttribution
import com.cardenaspiero255.gamehubultra.domain.RegressionBaselineSource
import com.cardenaspiero255.gamehubultra.domain.RegressionExternalFactor
import com.cardenaspiero255.gamehubultra.domain.RegressionFinding
import com.cardenaspiero255.gamehubultra.domain.RegressionMetric
import com.cardenaspiero255.gamehubultra.domain.RegressionReport
import com.cardenaspiero255.gamehubultra.domain.RegressionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegressionDetectorPresentationTest {
    private fun finding(
        metric: RegressionMetric = RegressionMetric.STARTUP,
        attribution: RegressionAttribution = RegressionAttribution.LIKELY_APP_REGRESSION,
        baselineMedian: Double = 2_000.0,
        recentMedian: Double = 5_000.0,
        baselineSessionCount: Int = 2,
        recentSessionCount: Int = 2,
        baselineSampleCount: Int = 80,
        recentSampleCount: Int = 70,
        baselineProfileNames: List<String> = listOf("BALANCED"),
        recentProfileNames: List<String> = listOf("BALANCED"),
        profileChanged: Boolean = false,
        baselineVersions: List<String> = listOf("1.0"),
        recentVersions: List<String> = listOf("1.0"),
        gameVersionChanged: Boolean = false,
        externalFactors: List<RegressionExternalFactor> = emptyList()
    ) = RegressionFinding(
        id = "id",
        packageName = "com.example.game",
        metric = metric,
        attribution = attribution,
        baselineMedian = baselineMedian,
        recentMedian = recentMedian,
        baselineSessionCount = baselineSessionCount,
        recentSessionCount = recentSessionCount,
        baselineSessionIds = listOf("b1", "b2").take(baselineSessionCount),
        recentSessionIds = listOf("r1", "r2").take(recentSessionCount),
        baselineSampleCount = baselineSampleCount,
        recentSampleCount = recentSampleCount,
        baselineProfileNames = baselineProfileNames,
        recentProfileNames = recentProfileNames,
        profileChanged = profileChanged,
        gameVersionChanged = gameVersionChanged,
        baselineVersions = baselineVersions,
        recentVersions = recentVersions,
        externalFactors = externalFactors
    )

    private fun report(
        status: RegressionStatus = RegressionStatus.CLEAR,
        baselineSource: RegressionBaselineSource? = RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS,
        baselineSessionCount: Int = 2,
        recentSessionCount: Int = 2,
        explicitBaselineSessionId: String? = null,
        findings: List<RegressionFinding> = emptyList(),
        dismissedFindingsCount: Int = 0
    ) = RegressionReport(
        packageName = "com.example.game",
        status = status,
        baselineSource = baselineSource,
        baselineSessionCount = baselineSessionCount,
        recentSessionCount = recentSessionCount,
        measuredSessionCount = 4,
        latestSessionId = "r2",
        explicitBaselineSessionId = explicitBaselineSessionId,
        findings = findings,
        dismissedFindingsCount = dismissedFindingsCount
    )

    @Test
    fun metricTitlesCoverEveryMetric() {
        assertEquals("Inicio de sesión más lento", RegressionDetectorPresentation.metricTitle(RegressionMetric.STARTUP))
        assertEquals("Mayor presión térmica", RegressionDetectorPresentation.metricTitle(RegressionMetric.THERMAL))
        assertEquals("Mayor consumo de batería", RegressionDetectorPresentation.metricTitle(RegressionMetric.BATTERY))
        assertEquals("Mayor latencia", RegressionDetectorPresentation.metricTitle(RegressionMetric.LATENCY))
    }

    @Test
    fun attributionCopyDistinguishesAppFromExternalConditions() {
        val likely = RegressionDetectorPresentation.attributionLabel(RegressionAttribution.LIKELY_APP_REGRESSION)
        val uncertain = RegressionDetectorPresentation.attributionLabel(
            RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS
        )
        assertEquals("Posible regresión de la app", likely)
        assertEquals("Condición externa incierta", uncertain)
        assertTrue(
            RegressionDetectorPresentation.attributionDetail(RegressionAttribution.LIKELY_APP_REGRESSION)
                .contains("Sin factores externos")
        )
        assertTrue(
            RegressionDetectorPresentation.attributionDetail(RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS)
                .contains("no se atribuye solo a la app")
        )
    }

    @Test
    fun comparisonLinesUseMeasuredUnitsAndNeverClaimCelsiusForThermal() {
        val startup = RegressionDetectorPresentation.comparisonLine(
            finding(baselineMedian = 2_000.0, recentMedian = 5_500.0)
        )
        assertEquals("Referencia: 2,0 s · Reciente: 5,5 s", startup)

        val thermal = RegressionDetectorPresentation.comparisonLine(
            finding(
                metric = RegressionMetric.THERMAL,
                baselineMedian = 2.0,
                recentMedian = 3.5
            )
        )
        assertTrue(thermal.contains("Referencia: nivel 2"))
        assertTrue(thermal.contains("Reciente: nivel 3,5"))
        assertTrue(thermal.contains("estado térmico de Android"))
        assertTrue(thermal.contains("no es temperatura en °C"))
        assertFalse(thermal.contains("Reciente: 3,5 °C"))

        val battery = RegressionDetectorPresentation.comparisonLine(
            finding(
                metric = RegressionMetric.BATTERY,
                baselineMedian = 8.0,
                recentMedian = 20.5
            )
        )
        assertEquals("Referencia: 8,0 %/h · Reciente: 20,5 %/h", battery)

        val latency = RegressionDetectorPresentation.comparisonLine(
            finding(
                metric = RegressionMetric.LATENCY,
                baselineMedian = 40.0,
                recentMedian = 125.4
            )
        )
        assertEquals("Referencia: 40 ms · Reciente: 125 ms", latency)
    }

    @Test
    fun evidenceLineReportsSamplesAndSessions() {
        val line = RegressionDetectorPresentation.evidenceLine(
            finding(
                baselineSessionCount = 2,
                recentSessionCount = 1,
                baselineSampleCount = 1,
                recentSampleCount = 30
            )
        )
        assertEquals(
            "Diagnóstico: 30 muestras en 1 sesión reciente frente a 1 muestra en 2 sesiones de referencia.",
            line
        )
    }

    @Test
    fun versionLineCoversMissingUnchangedAndChangedVersions() {
        assertTrue(
            RegressionDetectorPresentation.versionLine(
                finding(baselineVersions = emptyList(), recentVersions = emptyList())
            ).contains("sin dato medido")
        )
        assertEquals(
            "Versión del juego: 1.0.",
            RegressionDetectorPresentation.versionLine(finding())
        )
        assertEquals(
            "Versión del juego: 1.0 (referencia).",
            RegressionDetectorPresentation.versionLine(
                finding(recentVersions = emptyList())
            )
        )
        assertEquals(
            "Versión del juego: 1.0 → 1.1 (cambio en el juego).",
            RegressionDetectorPresentation.versionLine(
                finding(
                    baselineVersions = listOf("1.0"),
                    recentVersions = listOf("1.1"),
                    gameVersionChanged = true
                )
            )
        )
    }

    @Test
    fun profileHistoryLineMapsEnumNamesAndExplainsChanges() {
        assertTrue(
            RegressionDetectorPresentation.profileHistoryLine(
                finding(baselineProfileNames = emptyList(), recentProfileNames = emptyList())
            ).contains("sin dato medido")
        )
        assertEquals(
            "Perfil reciente: FPS balanceado (referencia sin perfil medido).",
            RegressionDetectorPresentation.profileHistoryLine(
                finding(baselineProfileNames = emptyList())
            )
        )
        // Raw names that are not known profiles stay visible instead of being invented.
        assertEquals(
            "Perfil reciente: CUSTOM (referencia sin perfil medido).",
            RegressionDetectorPresentation.profileHistoryLine(
                finding(baselineProfileNames = emptyList(), recentProfileNames = listOf("CUSTOM"))
            )
        )
        assertEquals(
            "Perfil: sin dato reciente (referencia: FPS balanceado).",
            RegressionDetectorPresentation.profileHistoryLine(
                finding(recentProfileNames = emptyList())
            )
        )
        assertEquals(
            "Perfil: cambió a X4 frente a la referencia (FPS balanceado).",
            RegressionDetectorPresentation.profileHistoryLine(
                finding(recentProfileNames = listOf("X4"), profileChanged = true)
            )
        )
        assertEquals(
            "Perfil: X4 (referencia: X4).",
            RegressionDetectorPresentation.profileHistoryLine(
                finding(recentProfileNames = listOf("X4"), baselineProfileNames = listOf("X4"))
            )
        )
        assertEquals(
            "Perfil: X4 (referencia: FPS balanceado).",
            RegressionDetectorPresentation.profileHistoryLine(
                finding(recentProfileNames = listOf("X4"))
            )
        )
    }

    @Test
    fun externalFactorsLineIsOmittedWhenNoFactorsAndListsKnownOnes() {
        assertNull(RegressionDetectorPresentation.externalFactorsLine(finding()))
        val line = RegressionDetectorPresentation.externalFactorsLine(
            finding(
                externalFactors = RegressionExternalFactor.entries
            )
        )
        assertEquals(
            "Condiciones externas: carga durante la sesión, modo ahorro de energía, " +
                "estado térmico inicial más alto, versión del juego distinta",
            line
        )
        RegressionExternalFactor.entries.forEach { factor ->
            assertTrue(RegressionDetectorPresentation.factorLabel(factor).isNotBlank())
        }
    }

    @Test
    fun statusAndBaselineLinesCoverEveryState() {
        assertEquals(
            "Aún no hay suficientes sesiones medidas para comparar con una referencia.",
            RegressionDetectorPresentation.statusLine(
                report(
                    status = RegressionStatus.INSUFFICIENT_DATA,
                    baselineSource = null,
                    baselineSessionCount = 0
                )
            )
        )
        assertEquals(
            "Referencia conocida buena fijada. Completa una sesión nueva para comparar.",
            RegressionDetectorPresentation.statusLine(
                report(
                    status = RegressionStatus.INSUFFICIENT_DATA,
                    baselineSource = RegressionBaselineSource.USER_MARKED_KNOWN_GOOD,
                    baselineSessionCount = 1,
                    recentSessionCount = 0,
                    explicitBaselineSessionId = "b1"
                )
            )
        )
        assertEquals(
            "Sin regresiones significativas frente a la referencia.",
            RegressionDetectorPresentation.statusLine(report())
        )
        assertEquals(
            "Sin regresiones visibles; 1 aviso descartado como falso positivo.",
            RegressionDetectorPresentation.statusLine(report(dismissedFindingsCount = 1))
        )
        assertEquals(
            "Sin regresiones visibles; 3 avisos descartados como falso positivo.",
            RegressionDetectorPresentation.statusLine(report(dismissedFindingsCount = 3))
        )
        assertEquals(
            "1 regresión detectada en las sesiones recientes.",
            RegressionDetectorPresentation.statusLine(
                report(status = RegressionStatus.FINDINGS, findings = listOf(finding()))
            )
        )
        assertEquals(
            "2 regresiones detectadas en las sesiones recientes.",
            RegressionDetectorPresentation.statusLine(
                report(
                    status = RegressionStatus.FINDINGS,
                    findings = listOf(finding(), finding(metric = RegressionMetric.THERMAL))
                )
            )
        )

        assertEquals(
            "Referencia: sesión conocida buena fijada por ti (1 sesión).",
            RegressionDetectorPresentation.baselineLine(
                report(
                    baselineSource = RegressionBaselineSource.USER_MARKED_KNOWN_GOOD,
                    baselineSessionCount = 1,
                    explicitBaselineSessionId = "b1"
                )
            )
        )
        assertEquals(
            "Referencia automática: 2 sesiones de referencia frente a 2 sesiones recientes.",
            RegressionDetectorPresentation.baselineLine(report())
        )
        assertEquals(
            "Referencia automática: 1 sesión de referencia frente a 3 sesiones recientes.",
            RegressionDetectorPresentation.baselineLine(
                report(baselineSessionCount = 1, recentSessionCount = 3)
            )
        )
        assertNull(
            RegressionDetectorPresentation.baselineLine(
                report(baselineSource = RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS, baselineSessionCount = 0)
            )
        )
        assertNull(
            RegressionDetectorPresentation.baselineLine(report(baselineSource = null))
        )
    }
}
