package com.galaxyalarm.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Paint inside existing card bounds. The host keeps its shape, ripple and hit area. */
internal fun Modifier.enamel(
    radius: Dp,
    tint: Color = Accent,
    luminous: Boolean = false,
) = drawWithCache {
    val corner = CornerRadius(radius.toPx())
    // Soft light across the top plane; no high-contrast outlines around every tile.
    val plane = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = .035f), Color.Transparent, Color.Black.copy(alpha = .10f)),
    )
    val reflected = Brush.radialGradient(
        listOf(tint.copy(alpha = if (luminous) .115f else .034f), Color.Transparent),
        center = Offset(size.width * .87f, 0f),
        radius = (size.width * .68f).coerceAtLeast(1f),
    )
    onDrawBehind {
        drawRoundRect(plane, cornerRadius = corner)
        drawRoundRect(reflected, cornerRadius = corner)
    }
}

/** Non-interactive artwork only occupies the space left after measuring the text. */
@Composable
internal fun Instrument(
    @DrawableRes icon: Int,
    modifier: Modifier,
    active: Boolean = true,
    monochrome: Boolean = false,
) {
    val bitmap = ImageBitmap.imageResource(icon)
    val colorFilter = remember(monochrome) {
        if (monochrome) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
    }
    val lift by animateFloatAsState(if (active) 1f else 0f, tween(240), label = "Instrument light")
    Canvas(modifier) {
        val room = minOf(size.width, size.height * 1.32f)
        if (room < 32.dp.toPx()) return@Canvas
        val side = (room * (.91f + .09f * lift)).roundToInt()
        val x = size.width - room / 2f
        val y = size.height / 2f + (1f - lift) * 2.dp.toPx()
        val contact = Offset(x, y + side * .41f)
        withTransform({
            scale(1f, .24f, contact)
        }) {
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.Black.copy(alpha = .65f), Color.Transparent),
                    center = contact, radius = side * .47f,
                ),
                radius = side * .47f, center = contact,
            )
        }
        drawImage(
            image = bitmap,
            dstOffset = IntOffset((x - side / 2f).roundToInt(), (y - side / 2f).roundToInt()),
            dstSize = IntSize(side, side),
            filterQuality = FilterQuality.Medium,
            alpha = .74f + .26f * lift,
            colorFilter = colorFilter,
        )
    }
}

/** Original heading and height, with a decorative tool at the trailing edge. */
@Composable
internal fun ToolHeading(title: String, @DrawableRes icon: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Instrument(icon, Modifier.weight(1f).height(42.dp))
    }
}

/** A short lift on selection, with no looping timeline or change to tab geometry. */
@Composable
internal fun ClockTabIcon(@DrawableRes icon: Int, label: String, selected: Boolean) {
    val focus by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(230),
        label = "Tab lift",
    )
    val pewter = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.38f) }) }
    Image(
        painter = painterResource(icon),
        contentDescription = label,
        colorFilter = if (selected) null else pewter,
        modifier = Modifier.size(24.dp).graphicsLayer {
            scaleX = 1f + .26f * focus
            scaleY = scaleX
            translationY = -1.dp.toPx() * focus
            alpha = .82f + .18f * focus
        },
    )
}
