package com.example.audiobookstreamer.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.ui.theme.UiSansFontFamily
import com.example.audiobookstreamer.ui.theme.tabular
import kotlin.math.abs

/**
 * Quiet, open editorial bottom sheet for adjusting playback speed from 0.75x to 3.0x
 * with natural audio pitch preserved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedControlSheet(
    currentSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val normalizedSpeed = PlaybackSpeedConfig.clampAndSnap(currentSpeed)
    val isDefaultSpeed = abs(normalizedSpeed - PlaybackSpeedConfig.DEFAULT_SPEED) < 0.01f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Open typographic header: editorial title + bare tabular speed readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Playback Speed",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!isDefaultSpeed) {
                        TextButton(
                            onClick = { onSpeedSelected(PlaybackSpeedConfig.DEFAULT_SPEED) },
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 26.dp)
                        ) {
                            Text(
                                text = "Reset to 1.0x",
                                style = MaterialTheme.typography.labelMedium.tabular()
                            )
                        }
                    }
                }

                Text(
                    text = PlaybackSpeedConfig.formatSpeed(normalizedSpeed),
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontFamily = UiSansFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ).tabular(),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Open slider directly on the sheet surface with minimal borderless steppers
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(
                        onClick = { onSpeedSelected(PlaybackSpeedConfig.stepDown(normalizedSpeed)) },
                        enabled = normalizedSpeed > PlaybackSpeedConfig.MIN_SPEED,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "−0.05",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            maxLines = 1
                        )
                    }

                    Slider(
                        value = normalizedSpeed,
                        onValueChange = { value ->
                            onSpeedSelected(PlaybackSpeedConfig.clampAndSnap(value))
                        },
                        valueRange = PlaybackSpeedConfig.MIN_SPEED..PlaybackSpeedConfig.MAX_SPEED,
                        steps = PlaybackSpeedConfig.SLIDER_STEPS,
                        modifier = Modifier.weight(1f)
                    )

                    TextButton(
                        onClick = { onSpeedSelected(PlaybackSpeedConfig.stepUp(normalizedSpeed)) },
                        enabled = normalizedSpeed < PlaybackSpeedConfig.MAX_SPEED,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "+0.05",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            maxLines = 1
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "0.75x",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                    Text(
                        text = "1.0x",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                    Text(
                        text = "3.0x",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                }
            }

            // Single soft borderless pill rail for quick presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val quickPresets = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                quickPresets.forEach { preset ->
                    val isSelected = abs(normalizedSpeed - preset) < 0.01f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                }
                            )
                            .clickable { onSpeedSelected(preset) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = PlaybackSpeedConfig.formatSpeed(preset),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ).tabular(),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }

            Text(
                text = "Preserves natural pitch · Saved per book",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
