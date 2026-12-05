package com.example.audiobookstreamer.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.ui.theme.UiSansFontFamily
import com.example.audiobookstreamer.ui.theme.tabular
import kotlin.math.abs

/**
 * Bottom sheet for adjusting playback speed from 0.75x to 3.0x (0.05x steps and presets)
 * with audio pitch preserved.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpeedControlSheet(
    currentSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val normalizedSpeed = PlaybackSpeedConfig.clampAndSnap(currentSpeed)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Playback speed",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = PlaybackSpeedConfig.formatSpeed(normalizedSpeed),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = UiSansFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ).tabular(),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onSpeedSelected(PlaybackSpeedConfig.stepDown(normalizedSpeed)) },
                    enabled = normalizedSpeed > PlaybackSpeedConfig.MIN_SPEED
                ) {
                    Text(
                        text = "-0.05",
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

                OutlinedButton(
                    onClick = { onSpeedSelected(PlaybackSpeedConfig.stepUp(normalizedSpeed)) },
                    enabled = normalizedSpeed < PlaybackSpeedConfig.MAX_SPEED
                ) {
                    Text(
                        text = "+0.05",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        maxLines = 1
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val quickPresets = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                quickPresets.forEach { preset ->
                    val isSelected = abs(normalizedSpeed - preset) < 0.01f
                    if (isSelected) {
                        Button(onClick = { onSpeedSelected(preset) }) {
                            Text(
                                text = PlaybackSpeedConfig.formatSpeed(preset),
                                style = MaterialTheme.typography.labelLarge.tabular(),
                                maxLines = 1
                            )
                        }
                    } else {
                        OutlinedButton(onClick = { onSpeedSelected(preset) }) {
                            Text(
                                text = PlaybackSpeedConfig.formatSpeed(preset),
                                style = MaterialTheme.typography.labelLarge.tabular(),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Text(
                text = "Keeps natural pitch and saves automatically for each book.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
