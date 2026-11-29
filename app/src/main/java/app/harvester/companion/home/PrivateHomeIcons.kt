package app.harvester.companion.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Original geometric diagonal shatter/dissolve slash icon for one-tap private session wipe.
 * Depicts a clean frame cleaved by a diagonal sweep with subtle dissolving shards.
 */
@Composable
fun PrivateDissolveSlashIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(20.dp),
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

        // Upper-left intact rounded corner bracket
        val upperFrame = Path().apply {
            moveTo(w * 0.20f, h * 0.62f)
            lineTo(w * 0.20f, h * 0.28f)
            quadraticTo(w * 0.20f, h * 0.18f, w * 0.30f, h * 0.18f)
            lineTo(w * 0.64f, h * 0.18f)
        }
        drawPath(
            path = upperFrame,
            color = tint.copy(alpha = 0.88f),
            style = strokeStyle,
        )

        // Crisp primary diagonal cleave slash
        drawLine(
            color = tint,
            start = Offset(w * 0.16f, h * 0.84f),
            end = Offset(w * 0.84f, h * 0.16f),
            strokeWidth = stroke * 1.12f,
            cap = StrokeCap.Round,
        )

        // Lower-right fractured corner dissolving away along the slash axis
        val fracturedEdge = Path().apply {
            moveTo(w * 0.80f, h * 0.42f)
            lineTo(w * 0.80f, h * 0.56f)
        }
        drawPath(
            path = fracturedEdge,
            color = tint.copy(alpha = 0.68f),
            style = strokeStyle,
        )

        val lowerEdge = Path().apply {
            moveTo(w * 0.44f, h * 0.82f)
            lineTo(w * 0.58f, h * 0.82f)
        }
        drawPath(
            path = lowerEdge,
            color = tint.copy(alpha = 0.68f),
            style = strokeStyle,
        )

        // Three geometric dissolve shards drifting out to the bottom-right
        fun drawShard(cx: Float, cy: Float, radius: Float, alpha: Float) {
            val shard = Path().apply {
                moveTo(cx, cy - radius)
                lineTo(cx + radius, cy)
                lineTo(cx, cy + radius)
                lineTo(cx - radius, cy)
                close()
            }
            drawPath(path = shard, color = tint.copy(alpha = alpha))
        }

        drawShard(w * 0.68f, h * 0.68f, w * 0.068f, 0.92f)
        drawShard(w * 0.82f, h * 0.74f, w * 0.052f, 0.72f)
        drawShard(w * 0.74f, h * 0.85f, w * 0.044f, 0.52f)
    }
}
