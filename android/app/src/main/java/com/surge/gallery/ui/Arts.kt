package com.surge.gallery.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.graphics.shapes.toPath

/**
 * The covers Gallery brings along for the albums every phone has. They are drawn with the colors of the theme each time, so they change with it. All of them are
 * made the same way: a calm ground, one large soft shape on it, and one thing in front of that in the strong color, with a single dot or piece in another one.
 */
object Arts {
    private val camera = listOf("camera-lens" to "Lens", "camera-body" to "Camera", "camera-view" to "Viewfinder")
    private val shots = listOf("shot-phone" to "Phone", "shot-cards" to "Stack of screens", "shot-cut" to "Selection")
    private val downs = listOf("down-arrow" to "Arrow", "down-cloud" to "Cloud", "down-folder" to "Folder")

    /** What there is for this album, each with a word for it; nothing for most of them. */
    fun of(dir: String): List<Pair<String, String>> = when (dir.substringAfterLast('/').lowercase()) {
        "camera" -> camera
        "screenshots" -> shots
        "download", "downloads" -> downs
        else -> emptyList()
    }
}

/** The colors of one cover: [deep] is written on the ground [back], [on] on the strong [main]. */
private class Hue(val back: Color, val soft: Color, val main: Color, val on: Color, val deep: Color, val spark: Color)

private fun hue(name: String, c: ColorScheme): Hue = when (name) {
    "camera-lens", "shot-phone", "down-arrow" -> hue(c.primaryContainer, c.primary, c.onPrimary, c.onPrimaryContainer, c.tertiary)
    "camera-body", "shot-cards", "down-cloud" -> hue(c.tertiaryContainer, c.tertiary, c.onTertiary, c.onTertiaryContainer, c.primary)
    else -> hue(c.secondaryContainer, c.secondary, c.onSecondary, c.onSecondaryContainer, c.primary)
}

/** Some dark palettes have a light container for a light color; the ground is the dark one that belongs to it then. */
private fun hue(back: Color, main: Color, on: Color, deep: Color, spark: Color): Hue {
    val pale = kotlin.math.abs(back.luminance() - main.luminance()) < .2f && main.luminance() > .5f
    val ground = if (pale) on else back
    return Hue(ground, lerp(ground, main, .2f), main, on, if (pale) main else deep, spark)
}

private fun blob(s: androidx.graphics.shapes.RoundedPolygon, r: Float, x: Float = 50f, y: Float = 50f) =
    s.toPath().asComposePath().apply { transform(Matrix().apply { translate(x - r, y - r); scale(2 * r, 2 * r) }) }
private val cookie by lazy { blob(MaterialShapes.Cookie9Sided, 47f) }
private val clover by lazy { blob(MaterialShapes.Clover4Leaf, 45f) }
private val sunny by lazy { blob(MaterialShapes.Sunny, 47f) }
private val hills by lazy { Path().apply { moveTo(-5f, 74f); cubicTo(12f, 50f, 26f, 48f, 42f, 66f); cubicTo(56f, 82f, 70f, 74f, 105f, 60f); lineTo(105f, 105f); lineTo(-5f, 105f); close() } }
private val range by lazy { Path().apply { moveTo(-5f, 88f); cubicTo(20f, 78f, 34f, 74f, 54f, 58f); cubicTo(66f, 48f, 78f, 50f, 105f, 82f); lineTo(105f, 105f); lineTo(-5f, 105f); close() } }

/** Draws a cover into this place, with corners of [r]. A place that isn't square cuts off the sides. */
fun DrawScope.art(name: String, x: Float, y: Float, w: Float, h: Float, r: Float, c: ColorScheme) {
    val u = hue(name, c)
    clipPath(Path().apply { addRoundRect(RoundRect(Rect(x, y, x + w, y + h), CornerRadius(r))) }) {
        drawRect(u.back, Offset(x, y), Size(w, h))
        val k = maxOf(w, h) / 100
        withTransform({ translate(x + (w - 100 * k) / 2, y + (h - 100 * k) / 2); scale(k, k, Offset.Zero) }) { thing(name, u) }
    }
}

private fun DrawScope.disc(c: Color, x: Float, y: Float, r: Float) = drawCircle(c, r, Offset(x, y))
private fun DrawScope.slab(c: Color, l: Float, t: Float, r: Float, b: Float, round: Float) = drawRoundRect(c, Offset(l, t), Size(r - l, b - t), CornerRadius(round))
private fun DrawScope.line(c: Color, wide: Float, vararg p: Float) =
    drawPath(Path().apply { moveTo(p[0], p[1]); for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1]) }, c, style = Stroke(wide, cap = StrokeCap.Round, join = StrokeJoin.Round))
private fun DrawScope.arrow(c: Color, wide: Float, x: Float, top: Float, tip: Float, wing: Float) { line(c, wide, x, top, x, tip); line(c, wide, x - wing, tip - wing, x, tip, x + wing, tip - wing) }

/** The corners of a frame, as in a viewfinder. */
private fun DrawScope.marks(c: Color, wide: Float, l: Float, t: Float, r: Float, b: Float, long: Float) {
    val q = long * .55f
    fun one(x: Float, y: Float, sx: Float, sy: Float) = drawPath(Path().apply {
        moveTo(x, y + sy * long); lineTo(x, y + sy * q); quadraticTo(x, y, x + sx * q, y); lineTo(x + sx * long, y)
    }, c, style = Stroke(wide, cap = StrokeCap.Round, join = StrokeJoin.Round))
    one(l, t, 1f, 1f); one(r, t, -1f, 1f); one(l, b, 1f, -1f); one(r, b, -1f, -1f)
}

/** In a field of 100 by 100. */
private fun DrawScope.thing(name: String, u: Hue) {
    when (name) {
        "camera-lens" -> {
            drawPath(cookie, u.soft)
            disc(u.main, 50f, 50f, 33f)
            disc(u.back, 50f, 50f, 26.5f)
            disc(u.deep, 50f, 50f, 22f)
            disc(u.main, 50f, 50f, 13f)
            disc(u.back, 42f, 41f, 5f)
            disc(u.back.copy(alpha = .7f), 58.5f, 59f, 2.6f)
            disc(u.spark, 83f, 17f, 6.5f)
        }
        "camera-body" -> {
            drawPath(clover, u.soft)
            slab(u.main, 36f, 25f, 64f, 46f, 7f)
            slab(u.main, 17f, 33f, 83f, 76f, 12f)
            disc(u.on, 50f, 54.5f, 16.5f)
            disc(u.main, 50f, 54.5f, 11.5f)
            disc(u.on, 46.3f, 50.8f, 2.8f)
            disc(u.spark, 73f, 43f, 4f)
        }
        "camera-view" -> {
            disc(u.spark, 66f, 36f, 10f)
            drawPath(range, u.soft)
            drawPath(hills, u.main)
            marks(u.deep, 4.6f, 17f, 17f, 83f, 83f, 17f)
        }
        "shot-phone" -> {
            drawPath(cookie, u.soft)
            slab(u.main, 32f, 16f, 68f, 84f, 9f)
            slab(u.back, 36f, 20f, 64f, 80f, 5.5f)
            slab(u.main, 40.5f, 26f, 59.5f, 46f, 4.5f)
            disc(u.back, 53.5f, 32f, 2.7f)
            slab(u.soft, 40.5f, 51f, 59.5f, 56f, 2.5f)
            slab(u.soft, 40.5f, 60f, 53f, 65f, 2.5f)
            disc(u.spark, 56f, 72f, 3.6f)
            marks(u.deep, 4.6f, 17f, 12f, 83f, 88f, 14f)
        }
        "shot-cards" -> {
            drawPath(sunny, u.soft)
            rotate(-15f, Offset(50f, 90f)) { slab(lerp(u.soft, u.main, .35f), 29f, 18f, 67f, 76f, 8f) }
            rotate(13f, Offset(50f, 90f)) { slab(lerp(u.soft, u.main, .65f), 33f, 18f, 71f, 76f, 8f) }
            slab(u.main, 30f, 22f, 70f, 84f, 8f)
            slab(u.on, 35f, 28f, 65f, 52f, 5f)
            disc(u.spark, 57f, 36f, 4f)
            slab(u.on, 35f, 58f, 65f, 63f, 2.5f)
            slab(u.on.copy(alpha = .6f), 35f, 68f, 54f, 73f, 2.5f)
        }
        "shot-cut" -> {
            slab(u.soft, 10f, 36f, 105f, 105f, 12f)
            slab(u.soft, 10f, -10f, 105f, 28f, 12f)
            slab(u.main, 29f, 32f, 55f, 45f, 6.5f)
            disc(u.on, 48.5f, 38.5f, 4.3f)
            disc(u.spark, 66f, 38.5f, 6.5f)
            slab(u.main, 29f, 53f, 72f, 59f, 3f)
            slab(u.main.copy(alpha = .6f), 29f, 64f, 56f, 70f, 3f)
            drawRoundRect(u.deep, Offset(19f, 21f), Size(62f, 58f), CornerRadius(7f), Stroke(3.2f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.2f, 6.8f))))
            for ((x, y) in listOf(19f to 21f, 81f to 21f, 19f to 79f, 81f to 79f)) { disc(u.back, x, y, 6.6f); disc(u.deep, x, y, 4.6f) }
        }
        "down-arrow" -> {
            drawPath(cookie, u.soft)
            disc(u.main, 50f, 50f, 33f)
            arrow(u.on, 6.5f, 50f, 31f, 56f, 11.5f)
            line(u.on, 6.5f, 36f, 67f, 64f, 67f)
            disc(u.spark, 83f, 17f, 6.5f)
        }
        "down-cloud" -> {
            drawPath(clover, u.soft)
            disc(u.main, 33f, 47f, 15f)
            disc(u.main, 52f, 38f, 19f)
            disc(u.main, 69f, 48.5f, 13.5f)
            slab(u.main, 22f, 40f, 78f, 62f, 11f)
            arrow(u.soft, 15f, 50f, 50f, 82f, 11.5f)
            arrow(u.deep, 6.5f, 50f, 50f, 82f, 11.5f)
            disc(u.spark, 81f, 23f, 5f)
        }
        "down-folder" -> {
            drawPath(sunny, u.soft)
            slab(lerp(u.main, u.deep, .35f), 18f, 25f, 48f, 50f, 7f)
            slab(lerp(u.main, u.deep, .35f), 18f, 32f, 82f, 70f, 7f)
            rotate(-5f, Offset(50f, 50f)) { slab(u.on, 27f, 25f, 72f, 60f, 5f); disc(u.spark, 62f, 33.5f, 4f) }
            slab(u.main, 15f, 43f, 85f, 80f, 9f)
            arrow(u.on, 5.6f, 50f, 51f, 70f, 8.5f)
        }
    }
}

/** One of the covers by itself. */
@Composable
fun Art(name: String, round: Dp, modifier: Modifier) { val c = scheme; Box(modifier) { Canvas(Modifier.fillMaxSize()) { art(name, 0f, 0f, size.width, size.height, round.toPx(), c) } } }
