package com.galaxyalarm.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/**
 * A read-only instrument. No pointer handler or clock of its own: the hands,
 * wheel positions and remaining duration all come from the existing controls.
 * Null progress is a neutral bezel, never an invented countdown.
 */
@Composable
internal fun Chronograph(
    progress: Float?,
    modifier: Modifier = Modifier,
    accent: Color = Next,
    content: @Composable BoxScope.() -> Unit,
) {
    val position = progress?.coerceIn(0f, 1f) ?: 0f
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.widthIn(max = 364.dp).fillMaxWidth().aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension * .492f
                val c = center
                // Satin bezel, illuminated from above left, with an inner lip.
                drawCircle(Brush.linearGradient(listOf(
                    Color(0xFF8A9AAF), Color(0xFF273952), Color(0xFF101823),
                    Color(0xFF3E5166), Color(0xFF1D293B)
                )), r)
                drawCircle(Brush.linearGradient(listOf(
                    Color(0xFF324156), Color(0xFF111B2C), Color(0xFF0B111C),
                )), r - 1.dp.toPx())
                drawCircle(Color(0xFF070C16), r * .93f)
                drawCircle(Brush.radialGradient(
                    colors = listOf(Color(0xFF15243B), Color(0xFF0A121E), Color(0xFF090F19)),
                    center = c + Offset(-.25f, -.50f) * r, radius = r * 1.40f,
                ), r * .915f)
                val track = r * .957f
                val stroke = Stroke(width = r * .027f, cap = StrokeCap.Round)
                drawCircle(Color(0xFF070D17), track, style = stroke)
                fun direction(f: Float): Offset {
                    val a = (f * 2.0 - .5) * Math.PI
                    return Offset(cos(a).toFloat(), sin(a).toFloat())
                }
                val fraction = position
                for (index in 0 until 120) {
                    val major = index % 10 == 0
                    val mid = index % 2 == 0
                    val arm = direction(index / 120f)
                    val mark = when {
                        major -> if (progress == null || index / 120f <= fraction) accent else OnSurfaceDim
                        mid -> Color(0xFF657892)
                        else -> Color(0xFF334359)
                    }
                    val len = when { major -> .824f; mid -> .852f; else -> .877f }
                    drawLine(
                        color = mark, start = c + arm * (r * len), end = c + arm * (r * .895f),
                        strokeWidth = if (major) 2.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                if (progress != null) {
                    val topLeft = c - Offset(track, track)
                    val diameter = Size(track * 2, track * 2)
                    if (fraction > 0f) {
                        drawArc(
                            brush = Brush.linearGradient(listOf(Accent, accent)),
                            startAngle = -90f, sweepAngle = 360f * fraction, useCenter = false,
                            topLeft = topLeft, size = diameter, style = stroke,
                        )
                    }
                    val tip = c + direction(fraction) * track
                    drawCircle(Brush.radialGradient(
                        listOf(accent.copy(alpha = .65f), Color.Transparent), tip, r * .107f,
                    ), r * .107f, tip)
                    drawCircle(accent, r * .037f, tip)
                    drawCircle(Color.White, r * .020f, tip)
                }
            }
            content()
        }
    }
}

@Composable
internal fun InstrumentButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val blue = Brush.linearGradient(listOf(Color(0xFF1959DE), Color(0xFF0C67C1), Color(0xFF006E9E)))
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 54.dp)
            .then(if (enabled) Modifier.background(blue, CircleShape) else Modifier),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
    ) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}
