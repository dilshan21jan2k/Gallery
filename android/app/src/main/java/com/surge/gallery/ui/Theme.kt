package com.surge.gallery.ui

import android.graphics.Typeface
import android.graphics.fonts.Font as GFont
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon as M3Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.surge.gallery.R
import com.surge.gallery.data.Prefs

/** A Material symbol: its outline and, when it has one, its filled shape. */
class Icon(private val line: String, private val solid: String?) {
    init { all += this }
    val outline by lazy { vector(line) }
    val filled by lazy { vector(solid ?: line) }
    fun path(fill: Boolean) = if (fill) solid ?: line else line

    private fun vector(d: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 960f, viewportHeight = 960f)
        .addGroup(translationY = 960f).addPath(addPathNodes(d), fill = SolidColor(Color.Black)).clearGroup().build()

    companion object {
        private val all = java.util.Collections.synchronizedList(ArrayList<Icon>(160))

        /** Reads the shapes of all icons ahead of time, so that no page has to do it in the moment it opens. */
        fun warm() { Ic.Add; all.toList().forEach { it.outline; it.filled } }
    }
}

@Composable
fun Sym(icon: Icon, fill: Boolean = false, size: Dp = 24.dp, tint: Color = LocalContentColor.current, label: String? = null, modifier: Modifier = Modifier) =
    M3Icon(if (fill) icon.filled else icon.outline, label, modifier.size(size), tint)

private fun part(res: Int, w: Int, round: Float? = null) = Font(
    res, FontWeight(w), variationSettings = if (round == null) FontVariation.Settings(FontVariation.weight(w)) else FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("ROND", round))
)

/** The font the phone writes its own menus in; "" when that is the plain one of Android. */
private val own: String by lazy {
    val r = android.content.res.Resources.getSystem()
    val id = r.getIdentifier("config_bodyFontFamily", "string", "android")
    if (id == 0) "" else r.getString(id).takeIf { it != "sans-serif" }.orEmpty()
}

/** The fonts to choose from. */
enum class Face(val id: String, val title: String, private val res: Int) {
    PHONE("", "System default", 0), GOOGLE("google", "Google Sans Flex", R.font.gsf);

    val text: FontFamily by lazy {
        when {
            this == GOOGLE -> FontFamily(listOf(400, 500, 600, 700).map { part(res, it, 0f) })
            own.isEmpty() -> FontFamily.Default
            else -> FontFamily(listOf(400, 500, 600, 700).map { Font(DeviceFontFamilyName(own), FontWeight(it)) })
        }
    }
    /** For titles. */
    val head: FontFamily by lazy { if (this == GOOGLE) FontFamily(part(res, 650, 100f)) else text }

    /** The same font for text drawn straight onto the grid. */
    fun draw(ctx: android.content.Context, w: Int): Typeface =
        if (res == 0) Typeface.create(if (own.isEmpty()) Typeface.DEFAULT else Typeface.create(own, Typeface.NORMAL), w, false)
        else Typeface.CustomFallbackBuilder(
            android.graphics.fonts.FontFamily.Builder(GFont.Builder(ctx.resources, res).setFontVariationSettings("'wght' $w").setWeight(w).build()).build()
        ).setSystemFallback("sans-serif").build()

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: PHONE }
}

val LocalFace = staticCompositionLocalOf { Face.PHONE }
val Sans @Composable get() = LocalFace.current.text
val Head @Composable get() = TextStyle(fontFamily = LocalFace.current.head, fontWeight = FontWeight(650), letterSpacing = (-.01).em)

private fun type(face: Face) = Typography().run {
    fun TextStyle.s() = copy(fontFamily = face.text)
    fun TextStyle.b(w: FontWeight = FontWeight.Bold) = copy(fontFamily = face.head, fontWeight = w)
    copy(
        displayLarge.s(), displayMedium.b(), displaySmall.b().copy(fontSize = 38.sp, letterSpacing = (-.5).sp), headlineLarge.s(), headlineMedium.b(), headlineSmall.b(FontWeight.SemiBold),
        titleLarge.b(FontWeight.SemiBold), titleMedium.s(), titleSmall.s(),
        bodyLarge.s().copy(letterSpacing = 0.sp), bodyMedium.s().copy(letterSpacing = 0.sp), bodySmall.s().copy(letterSpacing = 0.sp),
        labelLarge.s().copy(letterSpacing = 0.sp), labelMedium.s().copy(letterSpacing = 0.sp), labelSmall.s().copy(letterSpacing = 0.sp)
    )
}

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0B0B0B), surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1A1A1A), surfaceContainerHighest = Color(0xFF222222)
)

@Composable
fun dark(theme: String) = when (theme) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }

@Composable
fun GalleryTheme(p: Prefs, content: @Composable () -> Unit) {
    val dark = dark(p.theme)
    val ctx = LocalContext.current
    val face = Face.of(p.font)
    val colors = when {
        p.colors.isNotEmpty() -> palette(p.colors, dark)
        dark -> dynamicDarkColorScheme(ctx)
        else -> dynamicLightColorScheme(ctx)
    }
    CompositionLocalProvider(LocalFace provides face) {
        MaterialExpressiveTheme(
            colorScheme = if (dark && p.black) colors.black() else colors, typography = remember(face) { type(face) },
            shapes = Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp), RoundedCornerShape(32.dp)), content = content
        )
    }
}
