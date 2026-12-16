package com.cardenaspiero255.gamehubultra.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.cardenaspiero255.gamehubultra.domain.RegressionAttribution
import com.cardenaspiero255.gamehubultra.domain.RegressionBaselineSource
import com.cardenaspiero255.gamehubultra.domain.RegressionExternalFactor
import com.cardenaspiero255.gamehubultra.domain.RegressionFinding
import com.cardenaspiero255.gamehubultra.domain.RegressionMetric
import com.cardenaspiero255.gamehubultra.domain.RegressionReport
import com.cardenaspiero255.gamehubultra.domain.RegressionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RegressionDetectorCardRobolectricTest {
    @get:Rule val rule = createComposeRule()

    private fun finding(
        metric: RegressionMetric = RegressionMetric.THERMAL,
        attribution: RegressionAttribution = RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS
    ) = RegressionFinding(
        id = "finding-${metric.name}",
        packageName = "com.example.game",
        metric = metric,
        attribution = attribution,
        baselineMedian = 2.0,
        recentMedian = 3.0,
        baselineSessionCount = 2,
        recentSessionCount = 2,
        baselineSessionIds = listOf("b1", "b2"),
        recentSessionIds = listOf("r1", "r2"),
        baselineSampleCount = 80,
        recentSampleCount = 75,
        baselineProfileNames = listOf("BALANCED"),
        recentProfileNames = listOf("X4"),
        profileChanged = true,
        gameVersionChanged = true,
        baselineVersions = listOf("1.0"),
        recentVersions = listOf("1.1"),
        externalFactors = listOf(
            RegressionExternalFactor.HIGHER_START_THERMAL,
            RegressionExternalFactor.GAME_VERSION_CHANGED
        )
    )

    private fun report(
        status: RegressionStatus = RegressionStatus.FINDINGS,
        findings: List<RegressionFinding> = listOf(finding()),
        explicitBaselineSessionId: String? = null,
        dismissedFindingsCount: Int = 0
    ) = RegressionReport(
        packageName = "com.example.game",
        status = status,
        baselineSource = if (explicitBaselineSessionId != null) {
            RegressionBaselineSource.USER_MARKED_KNOWN_GOOD
        } else {
            RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS
        },
        baselineSessionCount = 2,
        recentSessionCount = if (explicitBaselineSessionId == "latest") 0 else 2,
        measuredSessionCount = 4,
        latestSessionId = "latest",
        explicitBaselineSessionId = explicitBaselineSessionId,
        findings = findings,
        dismissedFindingsCount = dismissedFindingsCount
    )

    @Test
    fun `missing report shows honest placeholder without action buttons`() {
        rule.setContent {
            MaterialTheme {
                RegressionDetectorCard(
                    gameName = null,
                    report = null,
                    onDismissFinding = {},
                    onSetLatestAsBaseline = {},
                    onClearBaseline = {},
                    onRestoreDismissed = {}
                )
            }
        }
        rule.onNodeWithTag("car63_regression_detector").assertExists()
        rule.onNodeWithText("Selecciona un juego con sesiones medidas para comparar regresiones.").assertExists()
        rule.onNodeWithTag("car63_set_baseline").assertDoesNotExist()
        rule.onNodeWithTag("car63_clear_baseline").assertDoesNotExist()
        rule.onNodeWithTag("car63_restore_dismissed").assertDoesNotExist()
    }

    @Test
    fun `findings render measured evidence and dispatch every action`() {
        val dismissed = mutableListOf<String>()
        var baselineSets = 0
        var baselineClears = 0
        var restores = 0
        rule.setContent {
            MaterialTheme {
                RegressionDetectorCard(
                    gameName = "Juego de prueba",
                    report = report(dismissedFindingsCount = 2),
                    onDismissFinding = { dismissed += it },
                    onSetLatestAsBaseline = { baselineSets += 1 },
                    onClearBaseline = { baselineClears += 1 },
                    onRestoreDismissed = { restores += 1 }
                )
            }
        }
        rule.onNodeWithText("Juego: Juego de prueba").assertExists()
        rule.onNodeWithText("Detector de regresiones").assertExists()
        rule.onNodeWithText("Mayor presión térmica").assertExists()
        rule.onNodeWithText("Condición externa incierta").assertExists()
        rule.onNodeWithText("Hay condiciones externas registradas; no se atribuye solo a la app.").assertExists()
        rule.onNodeWithText(
            "Referencia: nivel 2 · Reciente: nivel 3 (estado térmico de Android; no es temperatura en °C)"
        ).assertExists()
        rule.onNodeWithText(
            "Diagnóstico: 75 muestras en 2 sesiones recientes frente a 80 muestras en 2 sesiones de referencia."
        ).assertExists()
        rule.onNodeWithText("Perfil: cambió a X4 frente a la referencia (FPS balanceado).").assertExists()
        rule.onNodeWithText("Versión del juego: 1.0 → 1.1 (cambio en el juego).").assertExists()
        rule.onNodeWithText(
            "Condiciones externas: estado térmico inicial más alto, versión del juego distinta"
        ).assertExists()

        rule.onNodeWithTag("car63_dismiss_THERMAL")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("car63_set_baseline")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("car63_restore_dismissed")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("car63_clear_baseline").assertDoesNotExist()

        assertEquals(listOf("finding-THERMAL"), dismissed)
        assertEquals(1, baselineSets)
        assertEquals(1, restores)
        assertEquals(0, baselineClears)
    }

    @Test
    fun `known good baseline state swaps set button for clear button`() {
        var reportState by mutableStateOf(
            report(
                status = RegressionStatus.INSUFFICIENT_DATA,
                findings = emptyList(),
                explicitBaselineSessionId = "latest"
            )
        )
        var cleared = 0
        rule.setContent {
            MaterialTheme {
                RegressionDetectorCard(
                    gameName = "Juego de prueba",
                    report = reportState,
                    onDismissFinding = {},
                    onSetLatestAsBaseline = {},
                    onClearBaseline = { cleared += 1 },
                    onRestoreDismissed = {}
                )
            }
        }
        rule.onNodeWithText("Referencia conocida buena fijada. Completa una sesión nueva para comparar.")
            .assertExists()
        rule.onNodeWithText("Aún no hay suficientes sesiones medidas para comparar con una referencia.")
            .assertDoesNotExist()
        rule.onNodeWithTag("car63_set_baseline").assertDoesNotExist()
        rule.onNodeWithText("Referencia: sesión conocida buena fijada por ti (2 sesiones).").assertExists()
        rule.onNodeWithTag("car63_clear_baseline")
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, cleared)

        // Once a later session exists, the baseline is no longer the latest and can be re-marked.
        reportState = report(explicitBaselineSessionId = "older")
        rule.waitForIdle()
        rule.onNodeWithTag("car63_set_baseline").assertExists()
        rule.onNodeWithTag("car63_clear_baseline").assertExists()
    }

    @Test
    fun `clear report renders clear status and no dismiss buttons`() {
        rule.setContent {
            MaterialTheme {
                RegressionDetectorCard(
                    gameName = "Juego de prueba",
                    report = report(status = RegressionStatus.CLEAR, findings = emptyList()),
                    onDismissFinding = {},
                    onSetLatestAsBaseline = {},
                    onClearBaseline = {},
                    onRestoreDismissed = {}
                )
            }
        }
        rule.onNodeWithText("Sin regresiones significativas frente a la referencia.").assertExists()
        rule.onNodeWithTag("car63_dismiss_THERMAL").assertDoesNotExist()
        rule.onNodeWithTag("car63_restore_dismissed").assertDoesNotExist()
        rule.onNodeWithTag("car63_set_baseline").assertExists()
        rule.onNodeWithText("Mayor presión térmica").assertDoesNotExist()
    }
}
