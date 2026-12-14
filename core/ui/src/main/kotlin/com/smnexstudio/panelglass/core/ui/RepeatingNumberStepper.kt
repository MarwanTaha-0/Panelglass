package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** An exact value with one-step taps and accelerated holds. No narrow track to aim at. */
@Composable
fun RepeatingNumberStepper(
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var displayed by remember(range) { mutableIntStateOf(value.coerceIn(range)) }
    val minus = remember { MutableInteractionSource() }
    val plus = remember { MutableInteractionSource() }
    val subtracting by minus.collectIsPressedAsState()
    val adding by plus.collectIsPressedAsState()
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(value, range) {
        if (!subtracting && !adding) displayed = value.coerceIn(range)
    }
    val step: (Int) -> Unit = { amount ->
        val next = (displayed + amount).coerceIn(range)
        if (next != displayed) {
            displayed = next
            change(next)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        NumberStepButton(-1, displayed > range.first, minus, subtracting, step)
        Box(Modifier.widthIn(min = 40.dp), contentAlignment = Alignment.Center) {
            Text(numberedString(R.string.set_prefetch_value, displayed),
                fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 18.sp, color = Tokens.Ink)
        }
        NumberStepButton(1, displayed < range.last, plus, adding, step)
    }
}

@Composable
private fun NumberStepButton(
    direction: Int, enabled: Boolean, interactions: MutableInteractionSource,
    pressed: Boolean, step: (Int) -> Unit,
) {
    val latestStep by rememberUpdatedState(step)
    var repeated by remember { mutableStateOf(false) }
    val canRepeat by rememberUpdatedState(enabled)
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        repeated = false
        delay(400)
        var ticks = 0
        while (canRepeat) {
            repeated = true
            latestStep(direction * if (ticks >= 12) 10 else 1)
            ticks++
            delay(if (ticks >= 6) 65 else 115)
        }
    }
    IconButton(
        enabled = enabled, interactionSource = interactions,
        onClick = { if (!repeated) latestStep(direction); repeated = false },
    ) {
        Icon(
            if (direction < 0) Icons.Filled.Remove else Icons.Filled.Add,
            contentDescription = stringResource(if (direction < 0) R.string.set_number_decrease else R.string.set_number_increase),
            tint = if (enabled) Tokens.Ink else Tokens.InkFaint,
        )
    }
}
