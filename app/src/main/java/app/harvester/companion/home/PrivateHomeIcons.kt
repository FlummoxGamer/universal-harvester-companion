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
 * Minimal violet-glow flame & sweep emblem for one-tap private session clear,
 * blending cohesively with the obsidian (#090712) and soft-violet (#B794F4) Private Home UI.
 */
@Composable
fun PrivateSweepFlameIcon(
    primaryTint: Color = Color(0xFFE9D5FF),
    glowTint: Color = Color(0xFFA78BFA),
    modifier: Modifier = Modifier.size(21.dp),
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = (size.minDimension * 0.095f).coerceAtLeast(1.6f)
        val strokeStyle = Stroke(
            width = stroke,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        // Subtle inner flame core
        val outerFlame = Path().apply {
            moveTo(w * 0.50f, h * 0.14f)
            cubicTo(
                w * 0.68f, h * 0.32f,
                w * 0.78f, h * 0.48f,
                w * 0.74f, h * 0.66f
            )
            cubicTo(
                w * 0.71f, h * 0.79f,
                w * 0.61f, h * 0.86f,
                w * 0.50f, h * 0.86f
            )
            cubicTo(
                w * 0.34f, h * 0.86f,
                w * 0.24f, h * 0.72f,
                w * 0.27f, h * 0.56f
            )
            cubicTo(
                w * 0.29f, h * 0.44f,
                w * 0.37f, h * 0.36f,
                w * 0.40f, h * 0.31f
            )
            cubicTo(
                w * 0.42f, h * 0.39f,
                w * 0.46f, h * 0.43f,
                w * 0.48f, h * 0.44f
            )
            cubicTo(
                w * 0.46f, h * 0.31f,
                w * 0.47f, h * 0.21f,
                w * 0.50f, h * 0.14f
            )
            close()
        }

        drawPath(
            path = outerFlame,
            brush = Brush.verticalGradient(
                colors = listOf(
                    glowTint.copy(alpha = 0.24f),
                    glowTint.copy(alpha = 0.08f)
                )
            )
        )
        drawPath(
            path = outerFlame,
            brush = Brush.verticalGradient(
                colors = listOf(primaryTint, glowTint)
            ),
            style = strokeStyle
        )

        // Delicate inner ember arc
        val innerArc = Path().apply {
            moveTo(w * 0.43f, h * 0.69f)
            cubicTo(
                w * 0.44f, h * 0.59f,
                w * 0.50f, h * 0.54f,
                w * 0.54f, h * 0.49f
            )
            cubicTo(
                w * 0.58f, h * 0.58f,
                w * 0.60f, h * 0.67f,
                w * 0.54f, h * 0.74f
            )
        }
        drawPath(
            path = innerArc,
            color = primaryTint.copy(alpha = 0.86f),
            style = Stroke(
                width = stroke * 0.82f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

        // Tiny ascending spark dot above the tip
        drawCircle(
            color = glowTint.copy(alpha = 0.78f),
            radius = stroke * 0.55f,
            center = Offset(w * 0.68f, h * 0.21f)
        )
    }
}

