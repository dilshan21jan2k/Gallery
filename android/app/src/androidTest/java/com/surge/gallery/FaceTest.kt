package com.surge.gallery

import android.os.Environment
import android.util.Log
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.data.Library
import com.surge.gallery.image.Eyes
import com.surge.gallery.image.Found
import com.surge.gallery.image.People
import com.surge.gallery.image.PhoneEyes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Does the phone find the faces, and tell people apart? Needs public test photos in Pictures/Faces, with pairs.csv saying which two show the same person. */
@RunWith(AndroidJUnit4::class)
class FaceTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as App
    private val m get() = app.model
    private val dir = Environment.getExternalStorageDirectory().path + "/Pictures/Faces"
    private fun say(s: String) = Log.i("FaceTest", s)
    /** Without a screen nobody tells Compose's flows about changes, so this does. */
    private fun <T> ui(f: () -> T): T { var r: T? = null; ins.runOnMainSync { r = f(); Snapshot.sendApplyNotifications() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, f: () -> Boolean) { val end = System.currentTimeMillis() + 120_000; while (!ui(f)) { check(System.currentTimeMillis() < end) { "waited too long: $what" }; Thread.sleep(50) } }
    private val pairs by lazy { File(dir, "pairs.csv").readLines().drop(1).map { it.split(',') }.filter { it.size >= 3 }.map { Triple(it[0].trim(), it[1].trim(), it[2].trim() == "Yes") } }
    private fun like(a: Found, b: Found): Float { var s = 0; for (i in a.code.indices) s += a.code[i] * b.code[i]; return s / PhoneEyes.STEP / PhoneEyes.STEP }

    @Test fun whoIsWho() {
        val items = kotlinx.coroutines.runBlocking { Library.load(app) }.items.filter { it.dir == dir }.associateBy { File(it.path).name }.filterKeys { n -> pairs.any { it.first == n || it.second == n } }
        assertTrue("test photos are missing", items.size >= 25)
        // the two networks by themselves
        val eyes = PhoneEyes(app, m.vault)
        val t = System.nanoTime()
        val got = items.mapValues { val from = System.nanoTime(); eyes.look(it.value).also { l -> say("${it.key}: ${l.size} faces, ${(System.nanoTime() - from) / 1_000_000} ms") } }
        val ms = (System.nanoTime() - t) / 1_000_000 / items.size
        eyes.rest()
        say("${items.size} photos, $ms ms each, ${got.values.sumOf { it.size }} faces, none in ${got.filter { it.value.isEmpty() }.keys}")
        assertTrue(got.count { it.value.isEmpty() } <= 1)
        fun best(n: String) = got[n]?.maxByOrNull { (it.r - it.l) * (it.b - it.t) }
        val same = ArrayList<Float>(); val not = ArrayList<Float>()
        for ((a, b, yes) in pairs) { val s = like(best(a) ?: continue, best(b) ?: continue); if (yes) same += s else not += s }
        say("same ${same.size}: ${same.min()}, others ${not.size}: ${not.max()}")
        assertTrue(same.count { it > People.SAME } >= same.size * .97f)
        assertEquals(0, not.count { it > People.SAME })

    }

    /** The way through the app: every photo of these is looked at, the same people come together and get their pictures. The networks take half a minute per photo on a test phone, so made-up codes stand in for them here. */
    @Test fun together() {
        val who = HashMap<String, String>()
        fun top(n: String): String { var x = n; while (who.getOrPut(x) { x } != x) x = who[x]!!; return x }
        for ((a, b, yes) in pairs) if (yes) who[top(a)] = top(b) else { top(a); top(b) }
        val codes = who.keys.groupBy { top(it) }.values.withIndex().flatMap { (i, l) ->
            val r = java.util.Random(i.toLong()); val v = FloatArray(512) { r.nextGaussian().toFloat() }; val len = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
            l.map { it to ByteArray(512) { k -> (v[k] / len * PhoneEyes.STEP).toInt().coerceIn(-127, 127).toByte() } }
        }.toMap()
        Eyes.make = { _, _ -> object : Eyes {
            override fun look(item: com.surge.gallery.data.Item) = codes[File(item.path).name]?.let { listOf(Found(.3f, .2f, .7f, .8f, 1f, false, it)) }.orEmpty()
            override fun rest() {}
        } }
        ui { m.start() }
        until("photos") { m.lib != null && m.people.todo != null || m.people.asked }
        val some = kotlinx.coroutines.MainScope()
        val items = m.lib!!.items.filter { it.dir == dir && File(it.path).name in codes }
        ui { m.people.night = true; m.people.learn(some, m.lib!!.items, items) }
        until("people") { m.people.asked && m.people.todo == null && m.persons.isNotEmpty() }
        val all = ui { m.persons }
        say("people ${all.size}: ${all.map { it.ids.size }}")
        assertEquals(who.keys.groupBy { top(it) }.values.map { it.size }.filter { it >= 3 }.sortedDescending(), all.map { it.ids.size })
        // their pictures
        for (p in all) kotlinx.coroutines.runBlocking { m.people.picture(p, m.lib!!.byId[p.photo]) }.let { assertTrue("a picture of ${p.id}", it != null && it.width == it.height) }
        ui { m.people.night = false }
    }
}
