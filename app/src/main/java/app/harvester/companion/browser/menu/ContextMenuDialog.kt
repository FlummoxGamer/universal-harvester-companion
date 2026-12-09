package app.harvester.companion.browser.menu

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import mozilla.components.concept.engine.HitResult
import mozilla.components.feature.tabs.TabsUseCases

/**
 * Centered floating Material 3 Long-Press Context Menu card delegating preview header
 * and link/image/media sections to [ContextMenuSections].
 */
@Composable
fun ContextMenuDialog(
    hitResult: HitResult,
    pageUrl: String?,
    isPrivate: Boolean,
    tabsUseCases: TabsUseCases,
    onDismiss: () -> Unit,
    onOcrResult: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busyLabel by remember { mutableStateOf<String?>(null) }

    val imageUrl: String? = when (hitResult) {
        is HitResult.IMAGE -> hitResult.src
        is HitResult.IMAGE_SRC -> hitResult.src
        else -> null
    }
    val linkUrl: String? = when (hitResult) {
        is HitResult.IMAGE_SRC -> hitResult.uri
        is HitResult.UNKNOWN -> hitResult.src.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        else -> null
    }
    val videoUrl: String? = (hitResult as? HitResult.VIDEO)?.src
    val audioUrl: String? = (hitResult as? HitResult.AUDIO)?.src
    val emailValue: String? = (hitResult as? HitResult.EMAIL)?.src
    val phoneValue: String? = (hitResult as? HitResult.PHONE)?.src
    val geoValue: String? = (hitResult as? HitResult.GEO)?.src

    val titleHint: String? = when (hitResult) {
        is HitResult.IMAGE -> hitResult.title
        is HitResult.VIDEO -> hitResult.title
        is HitResult.AUDIO -> hitResult.title
        else -> null
    }

    Dialog(
        onDismissRequest = { if (busyLabel == null) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .systemBarsPadding()
                .padding(horizontal = 20.dp, vertical = 28.dp)
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .heightIn(max = 600.dp)
                .border(
                    width = 0.8.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(24.dp),
                ),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ContextMenuHeader(
                    imageUrl = imageUrl,
                    linkUrl = linkUrl,
                    videoUrl = videoUrl,
                    audioUrl = audioUrl,
                    emailValue = emailValue,
                    phoneValue = phoneValue,
                    geoValue = geoValue,
                    titleHint = titleHint,
                    referer = pageUrl,
                )

                HorizontalDivider(
                    thickness = 0.6.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )

                if (busyLabel != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.4.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = busyLabel.orEmpty(),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 6.dp),
                    ) {
                        if (!linkUrl.isNullOrBlank()) {
                            ContextMenuLinkSection(
                                linkUrl = linkUrl,
                                hasImage = !imageUrl.isNullOrBlank(),
                                isPrivate = isPrivate,
                                tabsUseCases = tabsUseCases,
                                onDismiss = onDismiss,
                            )
                        }

                        if (!imageUrl.isNullOrBlank()) {
                            ContextMenuImageSection(
                                imageUrl = imageUrl,
                                linkUrl = linkUrl,
                                pageUrl = pageUrl,
                                titleHint = titleHint,
                                isPrivate = isPrivate,
                                tabsUseCases = tabsUseCases,
                                scope = scope,
                                onBusyChange = { busyLabel = it },
                                onDismiss = onDismiss,
                                onOcrResult = onOcrResult,
                            )
                        }

                        ContextMenuMediaAndSchemesSection(
                            videoUrl = videoUrl,
                            audioUrl = audioUrl,
                            emailValue = emailValue,
                            phoneValue = phoneValue,
                            geoValue = geoValue,
                            titleHint = titleHint,
                            pageUrl = pageUrl,
                            isPrivate = isPrivate,
                            tabsUseCases = tabsUseCases,
                            onDismiss = onDismiss,
                        )
                    }
                }
            }
        }
    }
}
