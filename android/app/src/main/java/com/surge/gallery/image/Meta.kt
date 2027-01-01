package com.surge.gallery.image

import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.File
import java.io.InputStream
import kotlin.math.abs

/** What a photo's file says about itself. */
class Details(
    val camera: String?, val shot: String?, val lat: Double?, val lon: Double?, val lens: String?
)

/** Where the short video sits inside a motion photo. */
class Clip(val start: Long, val length: Long)

/** What a file tells in one reading: where the photo was taken and what kind it is, see [Kinds]. */
class Told(val at: DoubleArray?, val kind: Int)

/** The kinds that have lists of their own. Sums of these, because a selfie can be a portrait as well. */
object Kinds {
    const val SELFIE = 1
    const val PORTRAIT = 2
    const val PANO = 4
    const val SPHERE = 8

    /** The untouched picture that the camera keeps next to a portrait or an action pan. */
    fun original(name: String) = name.contains(".ORIGINAL.")

    /** What the camera wrote into the name, "PXL_20260101_101010101.PORTRAIT.jpg". */
    fun byName(name: String): Int {
        if (original(name)) return 0
        var k = 0
        if (name.contains(".PORTRAIT") || name.contains("_PORTRAIT")) k = PORTRAIT
        // names from before 2020: "PANO_….vr.jpg" goes all around
        if (name.contains(".PHOTOSPHERE") || name.startsWith("PANO_") && name.contains(".vr.")) k += SPHERE
        else if (name.contains(".PANO") || name.startsWith("PANO_")) k += PANO
        return k
    }

    private val type = Regex("""SpecialType-(PORTRAIT|PANORAMA|PANO|PHOTOSPHERE)\b""")
    private val lens = Regex("""\bfront\b""", RegexOption.IGNORE_CASE)
    private fun number(notes: String, name: String) = Regex("GPano:$name(?:=\"|>)(\\d+)").find(notes)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** What the notes (XMP) in the file say. */
    fun byNotes(notes: String): Int {
        var k = 0
        for (t in type.findAll(notes)) k = k or when (t.groupValues[1]) { "PORTRAIT" -> PORTRAIT; "PHOTOSPHERE" -> SPHERE; else -> PANO }
        if (k and (PANO or SPHERE) == 0 && notes.contains("GPano:ProjectionType")) {
            val w = number(notes, "CroppedAreaImageWidthPixels")
            val h = number(notes, "CroppedAreaImageHeightPixels")
            // a whole turn, from the sky to the ground
            k = k or if (notes.contains("equirectangular") && w > 0 && w == number(notes, "FullPanoWidthPixels") && w in h * 19 / 10..h * 21 / 10) SPHERE else PANO
        }
        return k
    }

    /** "Pixel 7 Pro front camera 2.74mm f/2.2" */
    fun front(lensName: String?) = lensName != null && lens.containsMatchIn(lensName)

    /** Samsung's camera leaves numbers at the end of the file instead. */
    private val selfies = setOf(0x900, 0x910, 0x970, 0x971, 0x980)
    private val focus = setOf(0xAB0, 0xAC0, 0xB40, 0xBC0, 0xBD0, 0xBE0, 0xC90, 0xCA0)
    fun byMarks(marks: Set<Int>) = (if (marks.any { it in selfies }) SELFIE else 0) or (if (marks.any { it in focus }) PORTRAIT else 0)

    fun marks(f: File): Set<Int> = runCatching {
        java.io.RandomAccessFile(f, "r").use { r ->
            fun part(at: Long, n: Int) = ByteArray(n).also { r.seek(at); r.readFully(it) }.let { java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN) }
            fun java.nio.ByteBuffer.word(at: Int) = String(array(), at, 4, Charsets.ISO_8859_1)
            val end = part(r.length() - 8, 8)
            val n = end.getInt(0)
            if (end.word(4) != "SEFT" || n !in 12..65536) return emptySet()
            val list = part(r.length() - 8 - n, n)
            if (list.word(0) != "SEFH") return emptySet()
            (0 until list.getInt(8)).takeWhile { 12 + it * 12 + 4 <= n }.mapTo(HashSet()) { list.getShort(12 + it * 12 + 2).toInt() and 0xFFFF }
        }
    }.getOrDefault(emptySet())
}

object Meta {
    private fun exif(item: Item, vault: Vault): ExifInterface =
        if (item.vault != null) vault.open(item).use { ExifInterface(it) } else ExifInterface(File(item.path))

    fun details(item: Item, vault: Vault): Details {
        if (item.video) {
            val p = if (item.vault == null) videoPlace(item.path) else null
            return Details(null, null, p?.get(0), p?.get(1), null)
        }
        val e = runCatching { exif(item, vault) }.getOrNull() ?: return Details(null, null, null, null, null)
        val make = e.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = e.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        val cam = when {
            model.isEmpty() -> make
            make.isEmpty() || model.startsWith(make, true) -> model
            else -> "$make $model"
        }
        val f = e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
        val t = e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
        val iso = e.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
        val mm = e.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        val shot = listOfNotNull(
            if (f > 0) "f/" + trim(f) else null,
            if (t >= 1) trim(t) + " s" else if (t > 0) "1/${Math.round(1 / t)} s" else null,
            if (mm > 0) "$mm mm" else null,
            if (iso > 0) "ISO $iso" else null
        ).joinToString(", ")
        val p = e.latLong
        return Details(cam.ifEmpty { null }, shot.ifEmpty { null }, p?.get(0), p?.get(1), e.getAttribute(ExifInterface.TAG_LENS_MODEL))
    }

    private fun trim(d: Double) = "%.1f".format(java.util.Locale.US, d).removeSuffix(".0")

    /** Latitude and longitude, or null, and the kind of the photo. */
    fun told(item: Item): Told {
        if (item.video) return Told(videoPlace(item.path), 0)
        val e = runCatching { ExifInterface(File(item.path)) }.getOrNull() ?: return Told(null, 0)
        val make = e.getAttribute(ExifInterface.TAG_MAKE).orEmpty()
        var k = e.getAttributeBytes(ExifInterface.TAG_XMP)?.decodeToString()?.let(Kinds::byNotes) ?: 0
        if (Kinds.front(e.getAttribute(ExifInterface.TAG_LENS_MODEL))) k = k or Kinds.SELFIE
        if (make.contains("samsung", true)) k = k or Kinds.byMarks(Kinds.marks(File(item.path)))
        // not every camera says so, but none takes a normal photo this long
        if (k == 0 && make.isNotEmpty() && maxOf(item.w, item.h) >= 4000 && maxOf(item.w, item.h) >= minOf(item.w, item.h) * 2.5f) k = Kinds.PANO
        return Told(e.latLong, k)
    }

    private val iso6709 = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""")

    private fun videoPlace(path: String): DoubleArray? = runCatching {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let { s ->
                iso6709.find(s)?.let { doubleArrayOf(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
            }
        }
    }.getOrNull()?.takeIf { it[0] != 0.0 || it[1] != 0.0 }

    /** The notes (XMP) that the camera left in the file. */
    fun notes(item: Item, vault: Vault): String? {
        if (item.video || !(item.mime == "image/jpeg" || item.mime == "image/heic" || item.mime == "image/heif")) return null
        return runCatching { exif(item, vault).getAttributeBytes(ExifInterface.TAG_XMP)?.decodeToString() }.getOrNull()
    }

    /** Finds the video inside a motion photo with the help of these [notes]. */
    fun clip(item: Item, vault: Vault, notes: String? = notes(item, vault)): Clip? {
        val len = motionLength(notes ?: return null) ?: return null
        // the size in the phone's list can be out of date after an edit
        val all = if (item.vault != null) item.size else File(item.path).length()
        if (len !in 1000 until all) return null
        val c = Clip(all - len, len)
        // every MP4 starts with a size and then the word "ftyp"
        val head = ByteArray(8)
        val ok = runCatching {
            if (item.vault != null) vault.channel(item).use { ch -> ch.position(c.start); ch.read(java.nio.ByteBuffer.wrap(head)) }
            else java.io.RandomAccessFile(item.path, "r").use { it.seek(c.start); it.readFully(head) }
            String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
        }.getOrDefault(false)
        return if (ok) c else null
    }

    fun motionLength(xmp: String): Long? {
        Regex("""MicroVideoOffset(?:="|>)(\d+)""").find(xmp)?.let { return it.groupValues[1].toLong() }
        for (m in Regex("""<Container:Item\b[^>]*>|<rdf:li\b[^>]*rdf:parseType="Resource"[^>]*>.*?</rdf:li>""", RegexOption.DOT_MATCHES_ALL).findAll(xmp)) {
            if (!m.value.contains("MotionPhoto")) continue
            Regex("""Item:Length(?:="|>)(\d+)""").find(m.value)?.let { return it.groupValues[1].toLong() }
        }
        return null
    }

    private val gps = arrayOf(
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LATITUDE_REF, ExifInterface.TAG_GPS_DEST_LONGITUDE, ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF, ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_TRACK_REF, ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_DOP,
        ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE, ExifInterface.TAG_GPS_MAP_DATUM,
        ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_BEARING_REF, ExifInterface.TAG_GPS_DEST_DISTANCE,
        ExifInterface.TAG_GPS_DEST_DISTANCE_REF, ExifInterface.TAG_GPS_DIFFERENTIAL, ExifInterface.TAG_GPS_H_POSITIONING_ERROR
    )

    fun canStrip(mime: String) = mime == "image/jpeg" || mime == "image/png" || mime == "image/webp"

    /** Takes the place out of this file; the picture itself isn't touched. */
    fun strip(f: File) {
        val e = ExifInterface(f)
        val xmp = e.getAttributeBytes(ExifInterface.TAG_XMP)?.decodeToString()
        val clean = xmp?.let(::noPlace)
        if (e.latLong == null && e.getAttribute(ExifInterface.TAG_GPS_DATESTAMP) == null && clean == xmp) return
        gps.forEach { e.setAttribute(it, null) }
        if (clean != xmp) e.setAttribute(ExifInterface.TAG_XMP, clean)
        e.saveAttributes()
        val now = ExifInterface(f)
        if (now.latLong != null || now.getAttributeBytes(ExifInterface.TAG_XMP)?.decodeToString()?.contains("GPSLatitude") == true) error("location is still there")
    }

    /** Some editors write the place a second time, into these notes. */
    fun noPlace(xmp: String) = xmp.replace(Regex("""\s*exif:GPS\w+="[^"]*""""), "").replace(Regex("""<exif:GPS(\w+)>.*?</exif:GPS\1>""", RegexOption.DOT_MATCHES_ALL), "")

    /** This kind of file can hold a date and a place that Gallery is able to change. */
    fun can(it: Item) = if (it.video) Mp4.can(it.mime) else canStrip(it.mime)

    /** Nothing in the file says when it was taken, and nothing can: then the file's own date is the date. */
    fun byFile(it: Item) = !can(it) && it.date == it.modified

    /** Writes a new date or place into this file, or takes the place out; the picture itself isn't touched. */
    fun edit(f: File, date: Long?, place: DoubleArray?, noPlace: Boolean) {
        if (noPlace || place != null) strip(f)
        if (date == null && place == null) return
        val e = ExifInterface(f)
        if (place != null) e.setLatLong(place[0], place[1])
        if (date != null) {
            val zone = java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochMilli(date))
            val text = java.time.LocalDateTime.ofEpochSecond(date / 1000, 0, zone).format(java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", java.util.Locale.US))
            for (t in listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_DATETIME)) e.setAttribute(t, text)
            for (t in listOf(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME)) e.setAttribute(t, if (zone.totalSeconds == 0) "+00:00" else zone.id.take(6))
            for (t in listOf(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME)) e.setAttribute(t, null)
        }
        e.saveAttributes()
        val now = ExifInterface(f)
        val p = now.latLong
        if (place != null && (p == null || abs(p[0] - place[0]) > .001 || abs(p[1] - place[1]) > .001)) error("the location wasn’t stored")
        if (date != null && now.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) != e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)) error("the date wasn’t stored")
    }

    /** Same picture data before and after, so a changed file can safely replace the original. */
    fun sameImage(a: File, b: File): Boolean {
        fun body(f: File) = f.inputStream().buffered(1 shl 18).use { runCatching { scan(it) }.getOrNull() }
        return (body(a) ?: return false) == body(b)
    }

    /** A checksum of the picture data: of a JPEG everything from there on, of a PNG or WebP the parts that hold the picture. */
    private fun scan(i: InputStream): Pair<Int, Long>? {
        val crc = java.util.zip.CRC32()
        val head = ByteArray(2)
        i.readNBytes(head, 0, 2)
        if (head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()) {
            while (true) {
                var b = i.read()
                if (b != 0xFF) return null
                while (b == 0xFF) b = i.read()
                val n = (i.read() shl 8 or i.read()) - 2
                if (n < 0) return null
                if (b == 0xDA) break
                i.skipNBytes(n.toLong())
            }
            val buf = ByteArray(1 shl 18)
            var total = 0
            while (true) { val r = i.read(buf); if (r < 0) break; crc.update(buf, 0, r); total += r }
            return total to crc.value
        }
        val png = head[0] == 0x89.toByte()
        if (!png && head[0] != 'R'.code.toByte()) return null
        i.skipNBytes(if (png) 6L else 10L)
        var total = 0
        val word = ByteArray(8)
        while (i.readNBytes(word, 0, 8) == 8) {
            val w = java.nio.ByteBuffer.wrap(word).order(if (png) java.nio.ByteOrder.BIG_ENDIAN else java.nio.ByteOrder.LITTLE_ENDIAN)
            val n = w.getInt(if (png) 0 else 4)
            val kind = String(word, if (png) 4 else 0, 4, Charsets.ISO_8859_1)
            if (n < 0) return null
            val body = i.readNBytes(n)
            if (kind in listOf("IDAT", "fdAT", "PLTE", "tRNS", "VP8 ", "VP8L", "ALPH", "ANMF")) { crc.update(body); total += n }
            i.skipNBytes(if (png) 4L else (n and 1).toLong())
        }
        return if (total == 0) null else total to crc.value
    }
}
