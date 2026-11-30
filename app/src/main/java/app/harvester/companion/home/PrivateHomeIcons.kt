package app.harvester.companion.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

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
