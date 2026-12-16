package com.cardenaspiero255.gamehubultra.ui.components

import com.cardenaspiero255.gamehubultra.domain.PerformanceProfile
import com.cardenaspiero255.gamehubultra.domain.RegressionAttribution
import com.cardenaspiero255.gamehubultra.domain.RegressionBaselineSource
import com.cardenaspiero255.gamehubultra.domain.RegressionExternalFactor
import com.cardenaspiero255.gamehubultra.domain.RegressionFinding
import com.cardenaspiero255.gamehubultra.domain.RegressionMetric
import com.cardenaspiero255.gamehubultra.domain.RegressionReport
import com.cardenaspiero255.gamehubultra.domain.RegressionStatus
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * CAR-63 presentation helpers. All values are measured local data; thermal
 * levels are Android status levels and never Celsius temperatures.
 */
internal object RegressionDetectorPresentation {
    private val SPANISH = Locale.forLanguageTag("es-ES")

    fun metricTitle(metric: RegressionMetric): String = when (metric) {
        RegressionMetric.STARTUP -> "Inicio de sesión más lento"
        RegressionMetric.THERMAL -> "Mayor presión térmica"
        RegressionMetric.BATTERY -> "Mayor consumo de batería"
        RegressionMetric.LATENCY -> "Mayor latencia"
    }

    fun attributionLabel(attribution: RegressionAttribution): String = when (attribution) {
        RegressionAttribution.LIKELY_APP_REGRESSION -> "Posible regresión de la app"
        RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS -> "Condición externa incierta"
    }

    fun attributionDetail(attribution: RegressionAttribution): String = when (attribution) {
        RegressionAttribution.LIKELY_APP_REGRESSION ->
            "Sin factores externos atípicos registrados; revisa el historial de perfiles y diagnósticos."
        RegressionAttribution.UNCERTAIN_EXTERNAL_CONDITIONS ->
            "Hay condiciones externas registradas; no se atribuye solo a la app."
    }

    fun comparisonLine(finding: RegressionFinding): String = when (finding.metric) {
        RegressionMetric.STARTUP ->
            "Referencia: ${seconds(finding.baselineMedian)} · Reciente: ${seconds(finding.recentMedian)}"

        RegressionMetric.THERMAL ->
            "Referencia: ${thermalLevel(finding.baselineMedian)} · " +
                "Reciente: ${thermalLevel(finding.recentMedian)} " +
                "(estado térmico de Android; no es temperatura en °C)"

        RegressionMetric.BATTERY ->
            "Referencia: ${percentPerHour(finding.baselineMedian)} · " +
                "Reciente: ${percentPerHour(finding.recentMedian)}"

        RegressionMetric.LATENCY ->
            "Referencia: ${milliseconds(finding.baselineMedian)} · " +
                "Reciente: ${milliseconds(finding.recentMedian)}"
    }

    fun evidenceLine(finding: RegressionFinding): String {
        val recentWord = if (finding.recentSessionCount == 1) "reciente" else "recientes"
        return "Diagnóstico: ${samplesLabel(finding.recentSampleCount)} en " +
            "${sessionsLabel(finding.recentSessionCount)} $recentWord frente a " +
            "${samplesLabel(finding.baselineSampleCount)} en " +
            "${sessionsLabel(finding.baselineSessionCount)} de referencia."
    }

    fun versionLine(finding: RegressionFinding): String {
        val baseline = finding.baselineVersions.joinToString("/")
        val recent = finding.recentVersions.joinToString("/")
        return when {
            baseline.isEmpty() && recent.isEmpty() ->
                "Versión del juego: sin dato medido."

            finding.gameVersionChanged ->
                "Versión del juego: $baseline → $recent (cambio en el juego)."

            recent.isNotEmpty() -> "Versión del juego: $recent."
            else -> "Versión del juego: $baseline (referencia)."
        }
    }

    fun profileHistoryLine(finding: RegressionFinding): String {
        val recent = profileNames(finding.recentProfileNames)
        val baseline = profileNames(finding.baselineProfileNames)
        return when {
            recent == null && baseline == null ->
                "Perfil: sin dato medido."

            recent != null && baseline == null ->
                "Perfil reciente: $recent (referencia sin perfil medido)."

            recent == null ->
                "Perfil: sin dato reciente (referencia: $baseline)."

            finding.profileChanged ->
                "Perfil: cambió a $recent frente a la referencia ($baseline)."

            else ->
                "Perfil: $recent (referencia: $baseline)."
        }
    }

    fun externalFactorsLine(finding: RegressionFinding): String? {
        if (finding.externalFactors.isEmpty()) return null
        return "Condiciones externas: " +
            finding.externalFactors.joinToString(", ") { factorLabel(it) }
    }

    fun factorLabel(factor: RegressionExternalFactor): String = when (factor) {
        RegressionExternalFactor.CHARGING_OBSERVED -> "carga durante la sesión"
        RegressionExternalFactor.POWER_SAVE_OBSERVED -> "modo ahorro de energía"
        RegressionExternalFactor.HIGHER_START_THERMAL -> "estado térmico inicial más alto"
        RegressionExternalFactor.GAME_VERSION_CHANGED -> "versión del juego distinta"
    }

    fun statusLine(report: RegressionReport): String = when {
        report.status == RegressionStatus.INSUFFICIENT_DATA &&
            report.explicitBaselineSessionId != null && report.recentSessionCount == 0 ->
            "Referencia conocida buena fijada. Completa una sesión nueva para comparar."

        report.status == RegressionStatus.INSUFFICIENT_DATA ->
            "Aún no hay suficientes sesiones medidas para comparar con una referencia."

        report.status == RegressionStatus.CLEAR && report.dismissedFindingsCount > 0 ->
            "Sin regresiones visibles; ${dismissedLabel(report.dismissedFindingsCount)} como falso positivo."

        report.status == RegressionStatus.CLEAR ->
            "Sin regresiones significativas frente a la referencia."

        else ->
            "${regressionLabel(report.findings.size)} en las sesiones recientes."
    }

    fun baselineLine(report: RegressionReport): String? = when (report.baselineSource) {
        RegressionBaselineSource.USER_MARKED_KNOWN_GOOD ->
            "Referencia: sesión conocida buena fijada por ti " +
                "(${sessionsLabel(report.baselineSessionCount)})."

        RegressionBaselineSource.AUTOMATIC_OLDER_SESSIONS -> if (report.baselineSessionCount > 0) {
            "Referencia automática: ${sessionsLabel(report.baselineSessionCount)} de referencia " +
                "frente a ${sessionsLabel(report.recentSessionCount)} recientes."
        } else {
            null
        }

        null -> null
    }

    private fun profileNames(names: List<String>): String? {
        if (names.isEmpty()) return null
        return names.joinToString(", ") { raw ->
            PerformanceProfile.entries.firstOrNull { it.name == raw }?.title ?: raw
        }
    }

    private fun sessionsLabel(count: Int): String =
        if (count == 1) "1 sesión" else "$count sesiones"

    private fun samplesLabel(count: Int): String =
        if (count == 1) "1 muestra" else "$count muestras"

    private fun dismissedLabel(count: Int): String =
        if (count == 1) "1 aviso descartado" else "$count avisos descartados"

    private fun regressionLabel(count: Int): String =
        if (count == 1) "1 regresión detectada" else "$count regresiones detectadas"

    private fun seconds(value: Double): String =
        String.format(SPANISH, "%.1f s", value / 1000.0)

    private fun percentPerHour(value: Double): String =
        String.format(SPANISH, "%.1f %%/h", value)

    private fun milliseconds(value: Double): String =
        String.format(SPANISH, "%.0f ms", value)

    private fun thermalLevel(value: Double): String {
        val rounded = value.roundToLong()
        return if (abs(value - rounded.toDouble()) < 1e-9) {
            "nivel $rounded"
        } else {
            String.format(SPANISH, "nivel %.1f", value)
        }
    }
}
