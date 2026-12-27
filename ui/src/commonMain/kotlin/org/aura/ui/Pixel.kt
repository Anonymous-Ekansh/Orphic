package org.aura.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.aura.resources.*
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.imageResource
import kotlin.math.*

private fun Float.stage(start: Float, end: Float): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

// The Android launch window and the first Compose frame use the same padded note.
@Composable
fun OrphicOpening(ready: Boolean, animate: Boolean, coldStart: Boolean) {
    var dismissed by rememberSaveable { mutableStateOf(!coldStart) }
    if (ready && (dismissed || !animate)) {
        SideEffect { dismissed = true }
        return
    }
    val time = remember { Animatable(0f) }
    LaunchedEffect(ready, animate) {
        if (ready && animate) {
            time.animateTo(1f, tween(1050, easing = LinearEasing))
            dismissed = true
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - time.value.stage(.77f, 1f) }
        .background(OnLime).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null, enabled = ready, onClickLabel = "Skip opening",
        ) { dismissed = true }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = time.value
            if (t > 0f) drawPulse(t)
        }
        Image(imageResource(Res.drawable.note), "Orphic", Modifier.size(192.dp).graphicsLayer {
            val settle = time.value.stage(.05f, .54f)
            translationY = -29.dp.toPx() * settle
            scaleX = 1f - .26f * settle + .045f * sin(settle * PI).toFloat()
            scaleY = scaleX
        })
        Text("orphic", fontFamily = FontFamily(Font(Res.font.pixelifysans)), color = Color.White,
            fontSize = 40.sp, lineHeight = 44.sp, modifier = Modifier.graphicsLayer {
                alpha = time.value.stage(.24f, .53f)
                translationY = (51f - 13f * alpha).dp.toPx()
            })
    }
}

private fun DrawScope.drawPulse(t: Float) {
    val reach = min(size.width * .47f, 254.dp.toPx())
    val pixel = min(4.dp.toPx(), reach / 42f)
    val origin = center - Offset(0f, 29.dp.toPx() * t.stage(.05f, .54f))
    // Two travelling crests fold towards the note, then break into small glints.
    for (side in -1..1 step 2) {
        for (i in 0..17) {
            val phase = t * 2.1f - (17 - i) * .025f
            val envelope = phase.stage(0f, .25f) * (1f - phase.stage(.43f, .93f))
            if (envelope <= 0f) continue
            val x = side * (reach * (.28f + i * .04f) - pixel * 2 * phase)
            val height = (envelope * (3 + (i * 7 % 5))).roundToInt()
            for (j in -height..height) {
                val tint = if (j == height && i % 3 == 0) Color.White else LimeFill
                drawRect(tint.copy(alpha = envelope * (1f - abs(j) * .075f)),
                    origin + Offset(x, j * pixel * 1.45f), Size(pixel, pixel))
            }
        }
        for (i in 0..8) {
            val a = (i * .68f + .23f) * side
            val travel = t.stage(.27f + i * .019f, .87f)
            val fade = sin(PI * travel).toFloat().coerceIn(0f, 1f)
            val pos = origin + Offset(cos(a), sin(a)) * (reach * (.29f + (.22f + i % 3 * .14f) * travel))
            val unit = pixel * if (i % 3 == 1) .85f else .62f
            val tint = (if (i % 2 == 0) LimeFill else Color.White).copy(alpha = fade)
            drawRect(tint, pos, Size(unit, unit))
            if (i % 3 == 1) for (sign in -1..1 step 2) {
                drawRect(tint, pos + Offset(sign * unit, 0f), Size(unit, unit))
                drawRect(tint, pos + Offset(0f, sign * unit), Size(unit, unit))
            }
        }
    }
}

// A state indicator, deliberately independent of audio samples. Updates only its canvas.
@Composable
internal fun PixelPulse(playing: Boolean, modifier: Modifier = Modifier, tint: Color = O.limeInk) {
    val running = playing && LocalMotion.current
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(running) {
        while (running) {
            delay(120)
            frame = (frame + 1) % 8
        }
    }
    Canvas(modifier.size(18.dp)) {
        val step = size.minDimension / 5f
        for (col in 0..4) {
            val count = when {
                !playing -> 1
                !running -> 5 - abs(2 - col) * 2
                else -> 1 + (4 - abs((frame + col * 3) % 8 - 4))
            }
            repeat(count) { row ->
                drawRect(tint, Offset((col + .12f) * step, (4.12f - row) * step), Size(step * .76f, step * .76f))
            }
        }
    }
}

// A short echo of the launch glints, only on a deliberate favourite action.
@Composable
internal fun PixelGlints(event: Int, tint: Color, modifier: Modifier) {
    if (event == 0 || !LocalMotion.current) return
    val progress = remember { Animatable(0f) }
    LaunchedEffect(event) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(440, easing = LinearEasing))
    }
    Canvas(modifier) {
        val t = progress.value
        if (t >= 1f) return@Canvas
        val unit = 3.dp.toPx() * (1f - .6f * t)
        for (i in 0..7) {
            val angle = (PI * (.25 * i + .12)).toFloat()
            val distance = (9 + (if (i % 2 == 0) 16 else 12) * (1f - (1f - t).pow(3))).dp.toPx()
            drawRect(tint.copy(alpha = 1f - t.stage(.2f, 1f)),
                center + Offset(cos(angle), sin(angle)) * distance - Offset(unit, unit) / 2f, Size(unit, unit))
        }
    }
}
