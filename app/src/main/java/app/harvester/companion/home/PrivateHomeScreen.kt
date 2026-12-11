package app.harvester.companion.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.theme.UhIconId

// --- Section: PrivateHomeIcons ---

/**
 * Minimal lavender-white geometric sweep broom glyph (icon-only, no backdrop circle)
 * designed to harmonize with the obsidian (#090712) and violet (#B794F4) Private Home UI.
 */
@Composable
fun PrivateSweepBroomIcon(
    primaryTint: Color = Color(0xFFF3EEFF),
    glowTint: Color = Color(0xFFB794F4),
    modifier: Modifier = Modifier.size(22.dp),
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = (size.minDimension * 0.088f).coerceAtLeast(1.65f)
        val strokeStyle = Stroke(
            width = stroke,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        // Geometric diagonal broom handle from top-right to mid-collar
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(primaryTint, glowTint),
                start = Offset(w * 0.80f, h * 0.16f),
                end = Offset(w * 0.50f, h * 0.46f),
            ),
            start = Offset(w * 0.80f, h * 0.16f),
            end = Offset(w * 0.50f, h * 0.46f),
            strokeWidth = stroke * 1.15f,
            cap = StrokeCap.Round,
        )

        // Sleek geometric ferrule / collar bar separating handle and sweep head
        drawLine(
            color = primaryTint,
            start = Offset(w * 0.42f, h * 0.38f),
            end = Offset(w * 0.58f, h * 0.54f),
            strokeWidth = stroke * 1.05f,
            cap = StrokeCap.Round,
        )

        // Flared geometric trapezoidal broom head sweeping toward bottom-left
        val sweepHead = Path().apply {
            moveTo(w * 0.42f, h * 0.41f)
            lineTo(w * 0.55f, h * 0.54f)
            lineTo(w * 0.40f, h * 0.82f)
            lineTo(w * 0.16f, h * 0.62f)
            close()
        }

        drawPath(
            path = sweepHead,
            brush = Brush.linearGradient(
                colors = listOf(
                    primaryTint.copy(alpha = 0.24f),
                    glowTint.copy(alpha = 0.12f),
                ),
                start = Offset(w * 0.48f, h * 0.47f),
                end = Offset(w * 0.20f, h * 0.78f),
            ),
        )
        drawPath(
            path = sweepHead,
            brush = Brush.linearGradient(
                colors = listOf(primaryTint, glowTint),
                start = Offset(w * 0.52f, h * 0.44f),
                end = Offset(w * 0.18f, h * 0.80f),
            ),
            style = strokeStyle,
        )

        // Geometric bristle separation strokes
        drawLine(
            color = glowTint.copy(alpha = 0.90f),
            start = Offset(w * 0.36f, h * 0.58f),
            end = Offset(w * 0.24f, h * 0.70f),
            strokeWidth = stroke * 0.78f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = primaryTint.copy(alpha = 0.85f),
            start = Offset(w * 0.44f, h * 0.63f),
            end = Offset(w * 0.32f, h * 0.76f),
            strokeWidth = stroke * 0.78f,
            cap = StrokeCap.Round,
        )

        // Subtle lavender-white motion trail along lower sweep arc
        val motionArc = Path().apply {
            moveTo(w * 0.49f, h * 0.83f)
            quadraticTo(w * 0.64f, h * 0.84f, w * 0.77f, h * 0.76f)
        }
        drawPath(
            path = motionArc,
            color = glowTint.copy(alpha = 0.82f),
            style = Stroke(width = stroke * 0.78f, cap = StrokeCap.Round),
        )
    }
}

// --- Section: PrivateHomeScreen ---

/**
 * Ultra-clean minimal Private Home screen shown when a new Private tab is opened.
 * Relies on the browser's main address bar for search and places a custom icon-only
 * Clear Private Session control in the top-right corner.
 */
@Composable
fun PrivateHomeScreen(
    privateTabCount: Int,
    hasTempSearches: Boolean,
    onClearPrivateSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isAddressBarBottom by SettingsPrefs.addressBarBottomFlow(context).collectAsState()

    val bgObsidian = Color(0xFF090712)
    val violetGlow = Color(0xFF7C3AED)
    val violetSoft = Color(0xFFB794F4)
    val cardSurface = Color(0xFF141024)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgObsidian)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        violetGlow.copy(alpha = 0.22f),
                        Color.Transparent,
                    ),
                    radius = 950f,
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding(),
    ) {
        if (privateTabCount > 0 || hasTempSearches) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = if (!isAddressBarBottom) 62.dp else 14.dp,
                        end = 16.dp,
                    )
                    .size(44.dp)
                    .semantics { contentDescription = "Clear private session" }
                    .clickable(
                        role = Role.Button,
                        onClick = onClearPrivateSession,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                PrivateSweepBroomIcon(
                    primaryTint = Color(0xFFF3EEFF),
                    glowTint = violetSoft,
                    modifier = Modifier.size(23.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                violetGlow.copy(alpha = 0.28f),
                                cardSurface,
                            )
                        )
                    )
                    .border(1.2.dp, violetSoft.copy(alpha = 0.36f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_PRIVATE_MODE_24),
                    contentDescription = "Private Browsing",
                    tint = Color.White,
                    modifier = Modifier.size(38.dp),
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Private Browsing",
                color = Color(0xFFF4F1FF),
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Cookies, site data, and history stay isolated and vanish when you close your private tabs.",
                color = Color(0xFFA79EC2),
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
