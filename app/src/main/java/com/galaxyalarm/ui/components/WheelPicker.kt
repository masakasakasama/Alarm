package com.galaxyalarm.ui.components

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** A single recessed selection plane for adjacent drums. */
internal fun Modifier.pickerBand(height: Dp = 42.dp) = drawWithCache {
    val h = height.toPx()
    val top = (size.height - h) / 2f
    val wash = Brush.verticalGradient(
        listOf(Color(0xFF2E4862), Color(0xFF1E344C), Color(0xFF152A43), Color(0xFF213751)),
        startY = top, endY = top + h,
    )
    onDrawBehind {
        drawRoundRect(
            brush = wash,
            topLeft = Offset(0f, top),
            size = Size(size.width, h),
            cornerRadius = CornerRadius(12.dp.toPx()),
        )
    }
}

/**
 * iOS 風の回転ホイール(ドラム)ピッカー。中央の項目が選択値。
 * loop=true で無限スクロール風(大きく繰り返したリストの中央から開始)。
 */
@Composable
fun WheelPicker(
    items: List<String>,
    initialIndex: Int,
    modifier: Modifier = Modifier,
    loop: Boolean = true,
    visibleCount: Int = 5,
    itemHeight: Dp = 42.dp,
    onSelectedIndex: (Int) -> Unit,
) {
    val realCount = items.size
    if (realCount == 0) return
    val density = LocalDensity.current
    val itemHeightPx = with(density) { itemHeight.toPx() }
    val half = visibleCount / 2

    val totalCount = if (loop) realCount * 1000 else realCount
    val loopBase = if (loop) realCount * 500 else 0
    val startIndex = (loopBase + initialIndex).coerceIn(0, totalCount - 1)

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)

    // 画面中央に来ている項目のインデックス。
    val centeredIndex by remember {
        derivedStateOf {
            val offsetItems = (listState.firstVisibleItemScrollOffset / itemHeightPx).roundToInt()
            listState.firstVisibleItemIndex + offsetItems
        }
    }
    LaunchedEffect(centeredIndex) {
        onSelectedIndex(((centeredIndex % realCount) + realCount) % realCount)
    }

    Box(
        modifier = modifier.height(itemHeight * visibleCount),
        contentAlignment = Alignment.Center
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(vertical = itemHeight * half),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(totalCount) { index ->
                val value = items[index % realCount]
                val distance = abs(index - centeredIndex)
                val alpha = when (distance) {
                    0 -> 1f
                    1 -> 0.45f
                    2 -> 0.22f
                    else -> 0.1f
                }
                Box(
                    Modifier.height(itemHeight).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = value,
                        fontSize = if (distance == 0) 30.sp else 21.sp,
                        fontWeight = if (distance == 0) FontWeight.Bold else FontWeight.Normal,
                        color = if (distance == 0) Color.White else MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * 時・分・AM/PM の3列ホイール。値は24時間制(hour24)で受け渡しするが、表示は12時間制。
 */
@Composable
fun WheelTimePicker(
    hour24: Int,
    minute: Int,
    onChange: (hour24: Int, minute: Int) -> Unit,
) {
    val hours = remember { (1..12).map { it.toString() } }
    val minutes = remember { (0..59).map { it.toString().padStart(2, '0') } }
    val ampm = remember { listOf("AM", "PM") }

    var hIndex by remember { mutableIntStateOf(if (hour24 % 12 == 0) 11 else hour24 % 12 - 1) }
    var mIndex by remember { mutableIntStateOf(minute.coerceIn(0, 59)) }
    var apIndex by remember { mutableIntStateOf(if (hour24 < 12) 0 else 1) }

    fun emit() {
        val h12 = hIndex + 1
        val h24 = when {
            apIndex == 0 && h12 == 12 -> 0
            apIndex == 0 -> h12
            h12 == 12 -> 12
            else -> h12 + 12
        }
        onChange(h24, mIndex)
    }

    Row(
        modifier = Modifier.fillMaxWidth(.77f).pickerBand(48.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        WheelPicker(hours, hIndex, Modifier.weight(1f), loop = true, visibleCount = 3, itemHeight = 48.dp) { newH ->
            val prev = hIndex
            hIndex = newH
            if ((prev == 10 && newH == 11) || (prev == 11 && newH == 10)) {
                apIndex = 1 - apIndex
            }
            emit()
        }
        Text(":", fontSize = 26.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 2.dp))
        WheelPicker(minutes, mIndex, Modifier.weight(1f), loop = true, visibleCount = 3, itemHeight = 48.dp) { mIndex = it; emit() }
        Spacer(Modifier.width(10.dp))
        key(apIndex) {
            WheelPicker(ampm, apIndex, Modifier.weight(1f), loop = false, visibleCount = 3, itemHeight = 48.dp) { apIndex = it; emit() }
        }
    }
}
