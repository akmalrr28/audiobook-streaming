package com.example.audiobookstreamer.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

/**
 * YouTube-style media seeker with a 3-layer track:
 * unbuffered background, lighter buffered-ahead bar, and solid current-position fill.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BufferedSeeker(
    value: Float,
    bufferedFraction: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isDragged by interactionSource.collectIsDraggedAsState()

    val clampedValue = value.coerceIn(0f, 1f)
    val clampedBuffered = bufferedFraction.coerceIn(0f, 1f)

    val sliderState = remember {
        SliderState(value = clampedValue)
    }

    LaunchedEffect(clampedValue, isDragged) {
        if (!isDragged) {
            sliderState.value = clampedValue
        }
    }

    val activeColor = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f)
    }
    val bufferedColor = if (enabled) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    }
    val inactiveColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Slider(
        state = sliderState,
        onValueChange = { newVal ->
            val safeVal = newVal.coerceIn(0f, 1f)
            sliderState.value = safeVal
            onValueChange(safeVal)
        },
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        interactionSource = interactionSource,
        thumb = {
            val thumbSize = if (isDragged) 20.dp else 16.dp
            Box(
                modifier = Modifier.size(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(thumbSize)
                        .background(color = activeColor, shape = CircleShape)
                )
            }
        },
        track = { state ->
            val playedFraction = state.value.coerceIn(0f, 1f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            ) {
                val trackHeight = size.height
                val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

                // 1. Unbuffered base track
                drawRoundRect(
                    color = inactiveColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, trackHeight),
                    cornerRadius = radius
                )

                // 2. Buffered-ahead track (lighter tint of primary)
                val bufferedWidth = (size.width * clampedBuffered).coerceIn(0f, size.width)
                if (bufferedWidth > 0f) {
                    drawRoundRect(
                        color = bufferedColor,
                        topLeft = Offset.Zero,
                        size = Size(bufferedWidth, trackHeight),
                        cornerRadius = radius
                    )
                }

                // 3. Played / current-position track (solid primary)
                val playedWidth = (size.width * playedFraction).coerceIn(0f, size.width)
                if (playedWidth > 0f) {
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset.Zero,
                        size = Size(playedWidth, trackHeight),
                        cornerRadius = radius
                    )
                }
            }
        },
        modifier = modifier.fillMaxWidth()
    )
}
