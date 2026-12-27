package org.aura.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import org.aura.core.Mood

// Each mark is designed on the same grid as the tiny player indicators.
internal enum class Mark(val pixels: String) {
    Spark("020/020/070/070/0f8/7ff/0f8/070/070/020/020"),
    Heart("000/18c/3de/7ff/7ff/3fe/1fc/0f8/070/020/000"),
    Clock("0f8/104/222/422/422/43a/402/202/104/0f8/000"),
    Stack("1ff/100/5fc/500/5fc/504/504/504/5fc/400/7fe"),
    Folder("000/3c0/7e0/41e/400/7ff/402/402/404/7fc/000"),
    Disc("0f8/104/20a/412/472/452/472/480/282/104/0f8"),
    Artist("070/0f8/0f8/0f8/070/000/1fc/3fe/7ff/7ff/000"),
    Search("1f0/208/404/404/404/208/1f8/00c/006/003/000"),
    Sound("000/020/024/124/525/525/525/124/024/020/000");

    val rows = pixels.split('/').map { it.toInt(16) }
}

private fun DrawScope.drawMark(mark: Mark, origin: Offset, step: Float, color: Color) {
    mark.rows.forEachIndexed { y, bits ->
        for (x in 0..10) if (bits and (1024 shr x) != 0) {
            drawRect(color, origin + Offset(x * step, y * step), Size(step, step))
        }
    }
}

@Composable
internal fun PixelMark(mark: Mark, color: Color = O.limeInk, side: Dp = 20.dp) {
    Canvas(Modifier.size(side)) {
        val step = (size.minDimension / 11).roundToInt().coerceAtLeast(1).toFloat()
        drawMark(mark, (center - Offset(step, step) * 5.5f).round().toOffset(), step, color)
    }
}

internal enum class Scene(
    val mood: Mood,
    val label: String,
    val sky: Long,
    val horizon: Long,
    val light: Long,
    val land: Long,
) {
    Coast(Mood.FeelGood, Mood.FeelGood.label, 0xffe25857, 0xffffb870, 0xffffeb9a, 0xff491630),
    Summit(Mood.Focus, Mood.Focus.label, 0xff151c57, 0xff638aec, 0xffdbfaff, 0xff0b143c),
    Moon(Mood.Chill, Mood.Chill.label, 0xff443197, 0xffe995bc, 0xffffd6be, 0xff251450),
    Circuit(Mood.Workout, Mood.Workout.label, 0xff07404a, 0xff41c89d, 0xffcaff69, 0xff052626),
    Dusk(Mood.Romance, Mood.Romance.label, 0xff8f1b53, 0xfffa7194, 0xffffb9c0, 0xff460e32),
    City(Mood.Party, Mood.Party.label, 0xff340c73, 0xffbe50c6, 0xfffc976d, 0xff170432),
    Rainy(Mood.RainyDay, Mood.RainyDay.label, 0xff132238, 0xff466b8c, 0xffc7e4ff, 0xff0a1320),
    Drive(Mood.LateDrive, Mood.LateDrive.label, 0xff1b1033, 0xffa6345d, 0xffff9e7d, 0xff0d071b),
    Sleep(Mood.Sleep, Mood.Sleep.label, 0xff0b0e26, 0xff2d2f66, 0xffe2e8ff, 0xff060714),
    Morning(Mood.Morning, Mood.Morning.label, 0xffd97f5c, 0xffffd59e, 0xfffff7d6, 0xff4f2c33);

    companion object {
        fun forMood(mood: Mood): Scene = entries.first { it.mood == mood }
    }
}

// Paint one tiny print per scene. Nearest-neighbour scaling keeps the edges crisp.
@Composable
internal fun Landscape(scene: Scene, modifier: Modifier) {
    val print = remember(scene) {
        val result = ImageBitmap(96, 60)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(result), Size(96f, 60f)) {
            drawScene(scene)
        }
        result
    }
    Canvas(modifier) {
        drawImage(print, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.None)
    }
}

private fun DrawScope.drawScene(scene: Scene) {
    val light = Color(scene.light)
    val land = Color(scene.land)
    val sky = Color(scene.sky)
    val horizon = Color(scene.horizon)
    val seed = scene.ordinal
    fun block(x: Int, y: Int, w: Int, h: Int, color: Color) {
        drawRect(color, Offset(x.toFloat(), y.toFloat()), Size(w.toFloat(), h.toFloat()))
    }
    fun circle(x: Int, y: Int, radius: Int, color: Color) {
        for (dy in -radius..radius) {
            val half = sqrt((radius * radius - dy * dy).toFloat()).roundToInt()
            block(x - half, y + dy, half * 2 + 1, 1, color)
        }
    }
    for (y in 0..59) block(0, y, 96, 1, lerp(sky, horizon, (y / 37f).coerceAtMost(1f)))
    repeat(22) { i ->
        val x = (i * 37 + 11 * seed) % 96
        val y = (i * i * 7 + seed * i + 3) % 28
        block(x, y, 1, 1, light.copy(alpha = .62f))
        if (i % 9 == 2) {
            block(x - 1, y, 3, 1, light)
            block(x, y - 1, 1, 3, light)
        }
    }
    when (scene) {
        Scene.Moon -> {
            circle(69, 17, 10, light)
            circle(73, 13, 9, lerp(sky, horizon, .34f))
        }
        Scene.Dusk -> {
            drawMark(Mark.Heart, Offset(57f, 6f), 2f, light)
            repeat(9) { i -> circle(i * 13, 37 - (i * 7) % 6, 10, horizon) }
        }
        Scene.Summit -> {
            for (i in 0..13) block(82 - i * 2, 6 + i, 2, 1, light.copy(alpha = (i + 1) / 14f))
        }
        Scene.Rainy -> {
            repeat(18) { i ->
                val rx = (i * 19 + 7) % 94
                val ry = (i * 11) % 36
                block(rx, ry, 1, 5, light.copy(alpha = 0.55f))
                block(rx - 1, ry + 5, 1, 4, light.copy(alpha = 0.35f))
            }
        }
        Scene.Sleep -> {
            circle(26, 15, 6, light.copy(alpha = 0.9f))
            circle(29, 13, 5, lerp(sky, horizon, 0.25f))
            repeat(12) { i ->
                val sx = (i * 29 + 13) % 92
                val sy = (i * 17 + 5) % 26
                block(sx, sy, 2, 2, light.copy(alpha = if (i % 2 == 0) 0.85f else 0.45f))
            }
        }
        Scene.Morning -> {
            circle(48, 32, 14, light)
            circle(48, 32, 10, Color(0xffffffff).copy(alpha = 0.65f))
            repeat(6) { i ->
                block(10 + i * 15, 16 + (i % 2) * 5, 12, 2, light.copy(alpha = 0.35f))
            }
        }
        Scene.Drive -> {
            circle(48, 28, 10, horizon)
            circle(48, 29, 6, light)
        }
        else -> {
            circle(68, 20, 12, light)
            if (scene == Scene.Circuit || scene == Scene.City) {
                for (i in 0..4) block(55, 19 + 3 * i, 27, 1, horizon)
            }
        }
    }
    for (x in 0..95) {
        val ridge = (4 * sin(.12 * x + seed) + 2 * cos(.31 * x)).roundToInt()
        val y = when (scene) {
            Scene.Summit -> 14 + min(abs(x - 24), abs(x - 74) + 5) * 3 / 4 + ridge / 2
            else -> 34 + ridge
        }
        block(x, y, 1, 60 - y, lerp(land, horizon, .42f))
        if (scene == Scene.Summit && y < 23) block(x, y, 1, 2 + x % 3, light)
        block(x, 40 + ridge / 2, 1, 28, land)
    }
    when (scene) {
        Scene.City -> repeat(17) { i ->
            val h = 5 + i * 11 % 18
            block(i * 6, 43 - h, 5, h, land)
            for (j in 1 until h / 3) block(i * 6 + j % 3 + 1, 43 - 3 * j, 1, 1, light)
        }
        Scene.Circuit -> {
            for (y in 36..59) {
                block(0, y, 96, 1, land)
                for (i in -5..5) block(65 + i * (y - 32), y, 1, 1, horizon)
            }
            for (y in listOf(36, 39, 44, 52)) block(0, y, 96, 1, horizon)
        }
        Scene.Moon, Scene.Coast -> {
            block(0, 35, 96, 25, lerp(land, sky, .55f))
            for (i in 0..9) block(60 + i * 5 % 9, 36 + i * 2, 12 - i, 1, light.copy(alpha = .75f))
            if (scene == Scene.Coast) {
                for (i in 0..19) block(84 - i / 4, 22 + i, 2, 1, land)
                for (i in -8..8) {
                    block(84 + i, 20 + i * i / 12, 2, 2, land)
                    block(84 + i / 2, 21 + i * i / 11, 2, 2, land)
                }
            }
        }
        Scene.Drive -> {
            for (y in 36..59) {
                block(0, y, 96, 1, land)
                val spread = ((y - 35) * 1.4f).roundToInt()
                block(48 - spread, y, 2, 1, horizon.copy(alpha = 0.72f))
                block(47 + spread, y, 2, 1, horizon.copy(alpha = 0.72f))
                if (y % 4 < 2) block(47, y, 2, 1, light.copy(alpha = 0.85f))
            }
        }
        Scene.Rainy -> repeat(14) { i ->
            val h = 6 + (i * 13) % 16
            block(i * 7, 45 - h, 6, h, land)
            for (j in 0 until h / 4) block(i * 7 + 2, 43 - j * 4, 2, 1, light.copy(alpha = 0.7f))
        }
        else -> for (x in 0..95 step 5) {
            val base = 40 - x * 17 % 7
            for (i in 0..4) block(x - i, base + i * 2, 1 + 2 * i, 3, land)
        }
    }
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, land.copy(alpha = .94f)), startY = 24f))
}
