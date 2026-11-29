package app.harvester.companion.browser.translate

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.concept.engine.translate.Language

@Composable
internal fun LanguagePickerButton(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "▾",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
internal fun SourceLanguageDropdown(
    expanded: Boolean,
    languages: List<Language>,
    isAutoDetect: Boolean,
    detectedCode: String?,
    selectedManualCode: String?,
    onSelectAuto: () -> Unit,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.heightIn(max = 340.dp)
    ) {
        val autoLabel = if (!detectedCode.isNullOrBlank()) {
            "Auto-detect (${UhTranslationManager.languageDisplayName(detectedCode)})"
        } else {
            "Auto-detect"
        }
        DropdownMenuItem(
            text = {
                Text(
                    text = autoLabel,
                    fontWeight = if (isAutoDetect) FontWeight.Bold else FontWeight.Medium,
                    color = if (isAutoDetect) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            },
            onClick = onSelectAuto
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
        languages.forEach { lang ->
            val isExplicitSelected = !isAutoDetect && lang.code.equals(selectedManualCode, ignoreCase = true)
            DropdownMenuItem(
                text = {
                    Text(
                        text = lang.localizedDisplayName ?: lang.code.uppercase(),
                        fontWeight = if (isExplicitSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isExplicitSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                },
                onClick = { onSelectLanguage(lang.code) }
            )
        }
    }
}

@Composable
internal fun TargetLanguageDropdown(
    expanded: Boolean,
    languages: List<Language>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.heightIn(max = 340.dp)
    ) {
        languages.forEach { lang ->
            val isSelected = lang.code.equals(selectedCode, ignoreCase = true)
            DropdownMenuItem(
                text = {
                    Text(
                        text = lang.localizedDisplayName ?: lang.code.uppercase(),
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                },
                onClick = { onSelect(lang.code) }
            )
        }
    }
}
