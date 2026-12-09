package app.harvester.companion.browser.menu

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mozilla.components.feature.tabs.TabsUseCases

@Composable
internal fun ContextMenuLinkSection(
    linkUrl: String,
    hasImage: Boolean,
    isPrivate: Boolean,
    tabsUseCases: TabsUseCases,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    if (hasImage) {
        ContextMenuSectionLabel("LINK")
    }
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_tab_modern_24,
        label = if (hasImage) "Open link in new tab" else "Open in new tab",
        onClick = {
            onDismiss()
            tabsUseCases.addTab(url = linkUrl, selectTab = true, private = isPrivate)
        },
    )
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_plus_24,
        label = if (hasImage) "Open link in background tab" else "Open in background tab",
        onClick = {
            onDismiss()
            tabsUseCases.addTab(url = linkUrl, selectTab = false, private = isPrivate)
            Toast.makeText(context, "Opened in background tab", Toast.LENGTH_SHORT).show()
        },
    )
    if (!isPrivate) {
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_private_mode_24,
            label = if (hasImage) "Open link in Private tab" else "Open in Private tab",
            onClick = {
                onDismiss()
                tabsUseCases.addTab(url = linkUrl, selectTab = true, private = true)
            },
        )
    }
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_copy_24,
        label = if (hasImage) "Copy link URL" else "Copy link address",
        onClick = {
            onDismiss()
            ContextMenuActions.copyCleanLink(
                context = context,
                label = "Link URL",
                rawUrl = linkUrl,
                isPrivate = isPrivate,
                defaultToast = "Link copied",
            )
        },
    )
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_share_24,
        label = if (hasImage) "Share link URL" else "Share link",
        onClick = {
            onDismiss()
            ContextMenuActions.shareText(context, linkUrl, "Share link")
        },
    )
    if (!hasImage) {
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_downloads_24,
            label = "Download link",
            onClick = {
                onDismiss()
                ContextMenuActions.enqueueSmartDownload(
                    context = context,
                    url = linkUrl,
                    fallbackPrefix = "download",
                    defaultMime = "application/octet-stream",
                    defaultExt = "bin",
                    isPrivate = isPrivate,
                )
            },
        )
    }
}

@Composable
internal fun ContextMenuImageSection(
    imageUrl: String,
    linkUrl: String?,
    pageUrl: String?,
    titleHint: String?,
    isPrivate: Boolean,
    tabsUseCases: TabsUseCases,
    scope: CoroutineScope,
    onBusyChange: (String?) -> Unit,
    onDismiss: () -> Unit,
    onOcrResult: (String) -> Unit,
) {
    val context = LocalContext.current
    val hasLink = !linkUrl.isNullOrBlank()
    val duplicateUrls = hasLink && ContextMenuActions.urlsMatch(linkUrl, imageUrl)

    if (hasLink) {
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        )
        ContextMenuSectionLabel("IMAGE")
    }

    ContextMenuActionRow(
        iconRes = R.drawable.ic_image_frame,
        label = "Preview image fullscreen",
        onClick = {
            onDismiss()
            ContextMenuActions.openFullscreenPreview(context, imageUrl, pageUrl, titleHint)
        },
    )
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_downloads_24,
        label = "Download image",
        onClick = {
            onDismiss()
            ContextMenuActions.enqueueSmartDownload(
                context = context,
                url = imageUrl,
                title = titleHint,
                fallbackPrefix = "image",
                defaultMime = "image/jpeg",
                defaultExt = "jpg",
                isPrivate = isPrivate,
                referer = pageUrl,
            )
        },
    )
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_copy_24,
        label = "Copy image",
        onClick = {
            onBusyChange("Copying image...")
            scope.launch {
                ContextMenuActions.copyImageBitmapToClipboard(context, imageUrl, pageUrl)
                onBusyChange(null)
                onDismiss()
            }
        },
    )
    if (!duplicateUrls) {
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_link_24,
            label = if (hasLink) "Copy image URL" else "Copy image link",
            onClick = {
                onDismiss()
                ContextMenuActions.copyCleanLink(
                    context = context,
                    label = "Image URL",
                    rawUrl = imageUrl,
                    isPrivate = isPrivate,
                    defaultToast = "Image link copied",
                )
            },
        )
    }
    if (imageUrl.startsWith("http://") || imageUrl.startsWith("https://")) {
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_google_lens_24,
            label = "Search image with Google Lens",
            onClick = {
                onDismiss()
                tabsUseCases.addTab(
                    url = ContextMenuActions.buildGoogleLensUrl(imageUrl),
                    selectTab = true,
                    private = isPrivate,
                )
            },
        )
    }
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_translate_24,
        label = "Extract text from image (OCR)",
        onClick = {
            onBusyChange("Scanning text in image...")
            scope.launch {
                val res = ContextMenuActions.extractTextFromImage(imageUrl, pageUrl)
                onBusyChange(null)
                val text = res.getOrNull().orEmpty()
                if (text.isNotBlank()) {
                    onDismiss()
                    onOcrResult(text)
                } else {
                    Toast.makeText(context, "No readable text found in image", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }
        },
    )
    if (!duplicateUrls) {
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_tab_modern_24,
            label = "Open image in new tab",
            onClick = {
                onDismiss()
                tabsUseCases.addTab(url = imageUrl, selectTab = true, private = isPrivate)
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_plus_24,
            label = "Open image in background tab",
            onClick = {
                onDismiss()
                tabsUseCases.addTab(url = imageUrl, selectTab = false, private = isPrivate)
                Toast.makeText(context, "Image opened in background tab", Toast.LENGTH_SHORT).show()
            },
        )
    }
    ContextMenuActionRow(
        iconRes = R.drawable.uh_ic_share_24,
        label = if (hasLink) "Share image file" else "Share image",
        onClick = {
            onBusyChange("Preparing image to share...")
            scope.launch {
                ContextMenuActions.shareImageFile(context, imageUrl, pageUrl)
                onBusyChange(null)
                onDismiss()
            }
        },
    )
}

@Composable
internal fun ContextMenuMediaAndSchemesSection(
    videoUrl: String?,
    audioUrl: String?,
    emailValue: String?,
    phoneValue: String?,
    geoValue: String?,
    titleHint: String?,
    pageUrl: String?,
    isPrivate: Boolean,
    tabsUseCases: TabsUseCases,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val mediaUrl = videoUrl ?: audioUrl
    if (!mediaUrl.isNullOrBlank()) {
        val isVideo = videoUrl != null
        val mediaWord = if (isVideo) "video" else "audio"
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_downloads_24,
            label = "Download $mediaWord",
            onClick = {
                onDismiss()
                ContextMenuActions.enqueueSmartDownload(
                    context = context,
                    url = mediaUrl,
                    title = titleHint,
                    fallbackPrefix = mediaWord,
                    defaultMime = if (isVideo) "video/mp4" else "audio/mpeg",
                    defaultExt = if (isVideo) "mp4" else "mp3",
                    isPrivate = isPrivate,
                    referer = pageUrl,
                )
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_tab_modern_24,
            label = "Open $mediaWord in new tab",
            onClick = {
                onDismiss()
                tabsUseCases.addTab(url = mediaUrl, selectTab = true, private = isPrivate)
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_copy_24,
            label = "Copy $mediaWord link",
            onClick = {
                onDismiss()
                ContextMenuActions.copyText(context, "Media URL", mediaUrl, "Media link copied")
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_share_24,
            label = "Share $mediaWord link",
            onClick = {
                onDismiss()
                ContextMenuActions.shareText(context, mediaUrl, "Share $mediaWord")
            },
        )
    }

    if (!emailValue.isNullOrBlank()) {
        val addr = emailValue.removePrefix("mailto:")
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_open_in_app_24,
            label = "Send email",
            onClick = {
                onDismiss()
                runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$addr"))) }
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_copy_24,
            label = "Copy email address",
            onClick = {
                onDismiss()
                ContextMenuActions.copyText(context, "Email", addr, "Email copied")
            },
        )
    }
    if (!phoneValue.isNullOrBlank()) {
        val num = phoneValue.removePrefix("tel:")
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_open_in_app_24,
            label = "Call number",
            onClick = {
                onDismiss()
                runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num"))) }
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_copy_24,
            label = "Copy phone number",
            onClick = {
                onDismiss()
                ContextMenuActions.copyText(context, "Phone", num, "Phone number copied")
            },
        )
    }
    if (!geoValue.isNullOrBlank()) {
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_location_24,
            label = "Open in Maps",
            onClick = {
                onDismiss()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(geoValue))) }
            },
        )
        ContextMenuActionRow(
            iconRes = R.drawable.uh_ic_copy_24,
            label = "Copy location",
            onClick = {
                onDismiss()
                ContextMenuActions.copyText(context, "Location", geoValue, "Location copied")
            },
        )
    }
}
