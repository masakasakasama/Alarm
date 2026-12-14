package com.galaxyalarm.ui.clock

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.galaxyalarm.R
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Ok
import com.galaxyalarm.ui.theme.Warn
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hands projected onto the rendered enamel face. Reuse the dashboard's existing wall
 * time rather than scheduling a separate ticker. Text always gets first claim
 * on width; on narrow layouts, the decorative dial can disappear entirely.
 */
@Composable
internal fun LiveDial(now: Long, modifier: Modifier) {
    val face = ImageBitmap.imageResource(R.drawable.lumen_dial)
    val time = remember(now) { Calendar.getInstance().apply { timeInMillis = now } }
    val minute = time.get(Calendar.MINUTE)
    val hour = time.get(Calendar.HOUR)
    // Restart at the minute boundary so the hand never winds backwards by 59s.
    val tick by key(now / 60_000L) {
        animateFloatAsState(
            time.get(Calendar.SECOND).toFloat(),
            animationSpec = tween(170),
            label = "Second hand",
        )
    }
    Canvas(modifier) {
        val side = minOf(size.width + 12.dp.toPx(), size.height + 41.dp.toPx()).roundToInt()
        if (side < 48.dp.toPx()) return@Canvas
        translate(size.width - side + 10.dp.toPx(), (size.height - side) * .5f) {
            val d = side.toFloat()
            drawOval(
                brush = Brush.radialGradient(
                    listOf(Color.Black.copy(alpha = .52f), Color.Transparent),
                    center = Offset(.50f, .957f) * d, radius = d * .40f,
                ),
                topLeft = Offset(.12f, .897f) * d,
                size = Size(.80f * d, .12f * d),
            )
            drawImage(
                image = face,
                dstSize = IntSize(side, side),
                filterQuality = FilterQuality.Medium,
            )
            // Orthographic projection: hub and two radius vectors in texture units.
            val hub = Offset(.44671f, .57055f) * d
            val right = Offset(.24600f, .02606f) * d
            val up = Offset(0f, -.25121f) * d
            fun hand(turns: Float, reach: Float, width: Float, paint: Color) {
                val radians = turns * 2.0 * Math.PI
                val axis = right * sin(radians).toFloat() + up * cos(radians).toFloat()
                val end = hub + axis * reach
                val shadow = Offset(.007f, .013f) * d
                drawLine(Color.Black.copy(alpha = .55f), hub + shadow, end + shadow, d * width, StrokeCap.Round)
                drawLine(paint, hub, end, d * width, StrokeCap.Round)
            }
            hand((hour + minute / 60f) / 12f, .53f, .043f, Color.White)
            hand(minute / 60f, .77f, .029f, Warn)
            hand(tick / 60f, .89f, .014f, Ok)
            drawCircle(AmColor, radius = .039f * d, center = hub)
            drawCircle(Color.White, radius = .014f * d, center = hub - Offset(.007f, .010f) * d)
        }
    }
}
