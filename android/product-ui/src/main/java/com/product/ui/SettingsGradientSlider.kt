package com.product.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/**
 * The [SettingsSliderRow] for colours: the track shows the range it sets and the thumb takes the colour
 * under the finger, so a hue or a shade is picked by sight instead of by number.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SettingsGradientSliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    stops: List<Color>,
    thumbColor: Color,
    onValueChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier.padding(
            start = ProductTokens.Settings.RowInset,
            end = ProductTokens.Settings.RowInset,
            top = ProductTokens.Spacing.Xxl,
            bottom = ProductTokens.Spacing.Xxs,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.width(ProductTokens.Spacing.Md))
            Text(
                valueText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Positional arguments: the parameter names differ between Material3 releases.
        val state = remember { SliderState(value.coerceIn(range.start, range.endInclusive), steps, range) }
        LaunchedEffect(value) {
            val clamped = value.coerceIn(range.start, range.endInclusive)
            if (state.value != clamped) state.value = clamped
        }
        Slider(
            state = state,
            onValueChange = onValueChange,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = valueText
            },
            colors = SliderDefaults.colors(
                thumbColor = thumbColor,
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent,
            ),
            track = {
                Box(
                    Modifier.fillMaxWidth().height(GRADIENT_TRACK).clip(CircleShape)
                        .background(Brush.horizontalGradient(stops)),
                )
            },
        )
    }
}

private val GRADIENT_TRACK = 8.dp
