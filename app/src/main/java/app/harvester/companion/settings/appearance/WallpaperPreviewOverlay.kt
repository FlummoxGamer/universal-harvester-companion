package app.harvester.companion.settings.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.Shortcut
import app.harvester.companion.UHBrand
import app.harvester.companion.home.ShortcutIcon

@Composable
internal fun PreviewHomeOverlay(
    overlayAlpha: Float,
    isLandscape: Boolean,
    hasCustomBg: Boolean,
    shortcuts: List<Shortcut>,
    titleColor: Color,
    shadowColor: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isLandscape) {
            Spacer(modifier = Modifier.height(52.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(
                    modifier = Modifier.widthIn(min = 120.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = UHBrand.NAME,
                        color = titleColor,
                        fontSize = 36.sp,
                        fontFamily = FontFamily(Font(R.font.logo_font)),
                        letterSpacing = 3.sp,
                        style = TextStyle(
                            shadow = if (!hasCustomBg) null else Shadow(shadowColor, Offset(0f, 2f), 8f),
                        ),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    PreviewShortcutRows(
                        shortcuts = shortcuts,
                        columns = 4,
                        titleColor = titleColor,
                        shadowColor = shadowColor,
                        hasCustomBg = hasCustomBg,
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.height(78.dp))
            Text(
                text = UHBrand.NAME,
                color = titleColor,
                fontSize = 42.sp,
                fontFamily = FontFamily(Font(R.font.logo_font)),
                letterSpacing = 3.sp,
                style = TextStyle(
                    shadow = if (!hasCustomBg) null else Shadow(
                        color = shadowColor,
                        offset = Offset(0f, 2f),
                        blurRadius = 8f,
                    ),
                ),
            )
            Spacer(modifier = Modifier.height(24.dp))
            PreviewShortcutRows(
                shortcuts = shortcuts,
                columns = 4,
                titleColor = titleColor,
                shadowColor = shadowColor,
                hasCustomBg = hasCustomBg,
            )
            Spacer(modifier = Modifier.weight(1f))
        }

        // Mock Home Address Bar anchored at the very bottom (Dim + Pan/Pinch stack above it)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Search or enter address",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
            )
            Text(
                text = "1",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun PreviewShortcutRows(
    shortcuts: List<Shortcut>,
    columns: Int,
    titleColor: Color,
    shadowColor: Color,
    hasCustomBg: Boolean,
) {
    shortcuts.chunked(columns).forEach { rowItems ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            rowItems.forEach { s ->
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                            .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        ShortcutIcon(
                            iconUrl = s.iconUrl,
                            pageUrl = s.url,
                            label = s.name,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = s.name,
                        color = titleColor,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        style = TextStyle(
                            shadow = if (!hasCustomBg) null else Shadow(
                                color = shadowColor,
                                offset = Offset(0f, 1.5f),
                                blurRadius = 6f,
                            ),
                        ),
                    )
                }
            }
            repeat(columns - rowItems.size) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}
