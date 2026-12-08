package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R

/**
 * Compact, unobtrusive quick-return pill shown when the active tab is scrolled out of view.
 */
@Composable
internal fun TabsTrayFloatingJumpPill(
    visible: Boolean,
    direction: JumpDirection,
    palette: TabsTrayPalette,
    onJumpToActive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.9f),
        modifier = modifier,
    ) {
        Surface(
            shape = CircleShape,
            color = palette.chromeBg,
            shadowElevation = if (palette.isDark) 8.dp else 4.dp,
            modifier = Modifier
                .height(34.dp)
                .border(
                    width = 1.dp,
                    color = palette.accent.copy(alpha = 0.50f),
                    shape = CircleShape,
                )
                .clip(CircleShape)
                .clickable(onClick = onJumpToActive),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.fx_ic_chevron_right_24),
                    contentDescription = if (direction == JumpDirection.UP) {
                        "Scroll up to active tab"
                    } else {
                        "Scroll down to active tab"
                    },
                    tint = palette.accent,
                    modifier = Modifier
                        .size(13.dp)
                        .graphicsLayer {
                            rotationZ = if (direction == JumpDirection.UP) -90f else 90f
                        },
                )
                Text(
                    text = "Active",
                    color = palette.onSurface,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
