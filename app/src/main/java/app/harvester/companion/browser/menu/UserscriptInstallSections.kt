package app.harvester.companion.browser.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.userscript.ParsedUserscript
import app.harvester.companion.userscript.UserscriptEntry
import app.harvester.companion.userscript.UserscriptRiskLevel
import app.harvester.companion.userscript.UserscriptRiskReport

@Composable
internal fun UserscriptInstallHeader(
    script: ParsedUserscript,
    existing: UserscriptEntry?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(id = R.drawable.fx_ic_scripts_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = script.displayName.ifBlank { script.name },
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val metaLine = buildString {
                if (existing != null && existing.version.isNotBlank()) {
                    append("v${existing.version} → v${script.version.ifBlank { "?" }}")
                } else if (script.version.isNotBlank()) {
                    append("v${script.version}")
                }
                if (script.author.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(script.author)
                }
            }
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (script.description.isNotBlank()) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = script.description,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun UserscriptRiskReportCard(
    report: UserscriptRiskReport,
    riskAccent: Color,
    needsRiskAck: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(riskAccent.copy(alpha = 0.11f))
            .border(1.dp, riskAccent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(
                    id = if (needsRiskAck) R.drawable.uh_ic_shield_slash_24
                    else R.drawable.uh_ic_shield_checkmark_24,
                ),
                contentDescription = null,
                tint = riskAccent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = when {
                    report.level == UserscriptRiskLevel.HIGH -> "High security risk detected"
                    needsRiskAck -> "Review security & permission changes"
                    else -> "Security check passed"
                },
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (report.findings.isEmpty()) {
            Text(
                text = "No suspicious patterns or unexpected permission escalations found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        } else {
            report.findings.forEach { finding ->
                val dotColor = when (finding.level) {
                    UserscriptRiskLevel.HIGH -> MaterialTheme.colorScheme.error
                    UserscriptRiskLevel.MEDIUM -> Color(0xFFF59E0B)
                    UserscriptRiskLevel.LOW -> Color(0xFF22C55E)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = finding.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = finding.detail,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun UserscriptCapabilitiesCard(report: UserscriptRiskReport) {
    Text(
        text = "This script asks permission to:",
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        report.capabilityGroups.forEach { cap ->
            Column {
                Text(
                    text = cap.title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = cap.summary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        }
        Text(
            text = "You can customize permissions anytime in script settings.",
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            fontSize = 11.sp,
        )
    }
}
