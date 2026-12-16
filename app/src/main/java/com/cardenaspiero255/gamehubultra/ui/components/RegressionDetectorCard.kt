package com.cardenaspiero255.gamehubultra.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cardenaspiero255.gamehubultra.R
import com.cardenaspiero255.gamehubultra.domain.RegressionFinding
import com.cardenaspiero255.gamehubultra.domain.RegressionReport

/**
 * CAR-63: read-only regression comparison with explicit false-positive
 * dismissal and an optional user-marked known-good baseline.
 */
@Composable
internal fun RegressionDetectorCard(
    gameName: String?,
    report: RegressionReport?,
    onDismissFinding: (String) -> Unit,
    onSetLatestAsBaseline: () -> Unit,
    onClearBaseline: () -> Unit,
    onRestoreDismissed: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("car63_regression_detector")) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.regression_detector_title),
                style = MaterialTheme.typography.titleLarge
            )
            if (report == null || gameName.isNullOrBlank()) {
                Text(
                    "Selecciona un juego con sesiones medidas para comparar regresiones.",
                    style = MaterialTheme.typography.bodySmall
                )
                return@Column
            }
            Text("Juego: $gameName", style = MaterialTheme.typography.labelLarge)
            Text(RegressionDetectorPresentation.statusLine(report))
            RegressionDetectorPresentation.baselineLine(report)?.let { line ->
                Text(line, style = MaterialTheme.typography.bodySmall)
            }
            report.findings.forEach { finding ->
                RegressionFindingRow(
                    finding = finding,
                    onDismiss = { onDismissFinding(finding.id) }
                )
            }
            if (
                report.latestSessionId != null &&
                report.explicitBaselineSessionId != report.latestSessionId
            ) {
                TextButton(
                    onClick = onSetLatestAsBaseline,
                    modifier = Modifier.testTag("car63_set_baseline")
                ) {
                    Text(stringResource(R.string.regression_detector_set_baseline))
                }
            }
            if (report.explicitBaselineSessionId != null) {
                TextButton(
                    onClick = onClearBaseline,
                    modifier = Modifier.testTag("car63_clear_baseline")
                ) {
                    Text(stringResource(R.string.regression_detector_clear_baseline))
                }
            }
            if (report.dismissedFindingsCount > 0) {
                TextButton(
                    onClick = onRestoreDismissed,
                    modifier = Modifier.testTag("car63_restore_dismissed")
                ) {
                    Text(stringResource(R.string.regression_detector_restore_dismissed))
                }
            }
        }
    }
}

@Composable
private fun RegressionFindingRow(
    finding: RegressionFinding,
    onDismiss: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            RegressionDetectorPresentation.metricTitle(finding.metric),
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            RegressionDetectorPresentation.attributionLabel(finding.attribution),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            RegressionDetectorPresentation.attributionDetail(finding.attribution),
            style = MaterialTheme.typography.bodySmall
        )
        Text(RegressionDetectorPresentation.comparisonLine(finding))
        Text(
            RegressionDetectorPresentation.evidenceLine(finding),
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            RegressionDetectorPresentation.profileHistoryLine(finding),
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            RegressionDetectorPresentation.versionLine(finding),
            style = MaterialTheme.typography.bodySmall
        )
        RegressionDetectorPresentation.externalFactorsLine(finding)?.let { line ->
            Text(line, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("car63_dismiss_${finding.metric.name}")
        ) {
            Text(stringResource(R.string.regression_detector_dismiss))
        }
    }
}
