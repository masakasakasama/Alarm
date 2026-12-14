package com.galaxyalarm.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Paint inside existing card bounds. The host keeps its shape, ripple and hit area. */
internal fun Modifier.enamel(
    radius: Dp,
    tint: Color = Accent,
    luminous: Boolean = false,
) = drawWithCache {
    val corner = CornerRadius(radius.toPx())
    val edge = Stroke(1.5.dp.toPx())
    val inset = Brush.verticalGradient(
        0f to Color.White.copy(alpha = .055f),
        .48f to Color.Transparent,
        1f to Color.Black.copy(alpha = .15f),
    )
    val reflection = Brush.radialGradient(
        colors = listOf(tint.copy(alpha = if (luminous) .19f else .075f), Color.Transparent),
        center = Offset(size.width * .91f, 0f),
        radius = (size.width * .78f).coerceAtLeast(1f),
    )
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = .29f),
        .50f to tint.copy(alpha = .10f),
        1f to tint.copy(alpha = if (luminous) .60f else .22f),
    )
    onDrawBehind {
        drawRoundRect(inset, cornerRadius = corner)
        drawRoundRect(reflection, cornerRadius = corner)
        drawRoundRect(rim, cornerRadius = corner, style = edge)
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
    val pewter = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.09f) }) }
    Image(
        painter = painterResource(icon),
        contentDescription = label,
        colorFilter = if (selected) null else pewter,
        modifier = Modifier.size(24.dp).graphicsLayer {
            scaleX = 1f + .21f * focus
            scaleY = scaleX
            translationY = -1.dp.toPx() * focus
            alpha = .72f + .28f * focus
        },
    )
}
