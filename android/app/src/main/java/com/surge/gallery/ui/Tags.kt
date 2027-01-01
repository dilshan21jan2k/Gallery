package com.surge.gallery.ui

import android.os.Build
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Kinds
import java.util.function.Consumer

/** What kind of photo it is, as the camera app wrote it into the file's name or its notes. */
enum class Kindly(val title: String, val icon: Icon, private val word: String) {
    PORTRAIT("Portrait", Ic.FramePerson, "PORTRAIT"),
    NIGHT("Night Sight", Ic.Bedtime, "NIGHT"),
    PANO("Panorama", Ic.PanoramaHorizontal, "PANO"),
    SPHERE("Photo sphere", Ic.PanoramaPhotosphere, "PHOTOSPHERE"),
    LONG("Long exposure", Ic.ShutterSpeed, "LONG_EXPOSURE"),
    PAN("Action pan", Ic.MotionBlur, "ACTION_PAN");

    companion object {
        private val word = Regex("""[._]([A-Z][A-Z_]+?)(?:-\d+)?(?=[.~])""")
        private val note = Regex("""SpecialType-([A-Z_]+)""")

        /** "PXL_20260101_101010101.PORTRAIT.jpg"; the untouched picture next to it is called ORIGINAL and gets no tag. */
        fun of(name: String, notes: String? = null): List<Kindly> {
            val words = word.findAll(name).map { it.groupValues[1] }.toHashSet()
            if ("ORIGINAL" in words) return emptyList()
            notes?.let { x -> note.findAll(x).forEach { words += it.groupValues[1] } }
            // the same rules as for the lists on the More tab
            val k = Kinds.byName(name) or (notes?.let(Kinds::byNotes) ?: 0)
            return entries.filter {
                when (it) { PORTRAIT -> k and Kinds.PORTRAIT != 0; PANO -> k and Kinds.PANO != 0; SPHERE -> k and Kinds.SPHERE != 0; else -> it.word in words }
            }
        }
    }
}

/** How much brighter than white the screen can be right now: 1 is not at all. 0 when this screen never can. */
@Composable
private fun headroom(): MutableFloatState {
    val view = LocalView.current
    val now = remember { mutableFloatStateOf(if (Build.VERSION.SDK_INT >= 34) 1f else 0f) }
    if (Build.VERSION.SDK_INT >= 34) DisposableEffect(view) {
        val s: Display? = view.display
        val see = Consumer<Display> { now.floatValue = it.hdrSdrRatio }
        if (s == null || !s.isHdrSdrRatioAvailable) now.floatValue = 0f
        else { now.floatValue = s.hdrSdrRatio; s.registerHdrSdrRatioChangedListener(view.context.mainExecutor, see) }
        onDispose { if (now.floatValue > 0f) s?.unregisterHdrSdrRatioChangedListener(see) }
    }
    return now
}

@Composable
private fun Chip(icon: Icon, label: String, click: () -> Unit) {
    Box(Modifier.size(28.dp).clip(CircleShape).background(LocalTone.current.chip).clickable(onClick = click), Alignment.Center) { Sym(icon, true, 17.dp, LocalTone.current.ink, label) }
}

@Composable
private fun Word(text: String, lit: Boolean, click: () -> Unit) {
    val t = LocalTone.current
    Box(Modifier.height(28.dp).clip(CircleShape).background(if (lit) t.ink else t.chip).clickable(onClick = click).padding(horizontal = 9.dp), Alignment.Center) {
        Text(text, color = if (lit) t.bar else t.ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight(700), maxLines = 1)
    }
}

/** The tags at the top of an open photo. HDR lights up while the screen really shows more brightness, and a tap compares. */
@Composable
fun Tags(m: Model, v: ViewerState, it: Item, glows: Boolean, motion: Boolean, notes: String?) {
    val kinds = remember(it.name, notes) { Kindly.of(it.name, notes) }
    Row(Modifier.padding(end = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        if (glows) {
            // the number changes many times a second while the screen gets brighter
            val ratio = headroom()
            val lit by remember(v, ratio) { derivedStateOf { v.hdr && ratio.floatValue > 1.02f } }
            Word("HDR", lit) {
                when {
                    !m.prefs.hdr -> m.say("Extra brightness is off in Settings, Viewing")
                    ratio.floatValue == 0f -> m.say("This screen can’t show extra brightness")
                    else -> { v.flat = !v.flat; m.say(if (v.flat) "Extra brightness off, to compare" else "Extra brightness on") }
                }
            }
        }
        if (motion) Chip(Ic.MotionPhotosOn, "Motion photo") { m.say("Motion photo. Hold the photo to see it move.") }
        for (k in kinds) Chip(k.icon, k.title) { m.say(k.title) }
        if (it.raw) Word("RAW", false) { m.say("RAW photo") }
        if (it.gif) Word("GIF", false) { m.say("Animated picture") }
    }
}
