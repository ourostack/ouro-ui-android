package bot.ouro.ui.hx

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/** A file with more bytes than this is saved afresh to be kept, because a small picture can have any amount of other data in it. */
private const val MANY_BYTES = 1 shl 20

/** How many pixels a side a picture from the app's files may have. */
private const val MOST_PIXELS = 1024

/**
 * What a picture's own bytes say before anything decodes them, since they may be a stranger's. [end] is where the picture
 * ends in them, and [orientation] is EXIF's, from 1 to 8.
 */
internal class PictureFacts(val width: Int, val height: Int, val end: Int, val orientation: Int)

/** Reads [PictureFacts] by the bytes alone. Null for anything but a whole PNG, JPEG or WebP of 1024 pixels a side at most. */
internal object PictureBytes {
    fun factsOf(bytes: ByteArray): PictureFacts? =
        runCatching { png(bytes) ?: jpeg(bytes) ?: webp(bytes) }.getOrNull()?.takeIf { it.width in 1..MOST_PIXELS && it.height in 1..MOST_PIXELS }

    /** The picture, turned the way it says, or null when Android can't draw it. One that moves gives its first frame. */
    fun draw(bytes: ByteArray, facts: PictureFacts): Bitmap? {
        // Android reads the size by itself here, still without decoding, and has to agree.
        val seen = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, facts.end, seen)
        if (seen.outWidth != facts.width || seen.outHeight != facts.height) return null
        val flat = BitmapFactory.decodeByteArray(bytes, 0, facts.end) ?: return null
        val turn = turn(facts.orientation)
        val turned = if (turn == null) flat else Bitmap.createBitmap(flat, 0, 0, flat.width, flat.height, turn, false)
        // So that one drawn far smaller than it is stays smooth.
        turned.setHasMipMap(true)
        return turned
    }

    /** The picture to keep: [bytes], or its pixels alone when those are many. Null when Android can't draw it. */
    fun small(bytes: ByteArray, facts: PictureFacts): Pair<ByteArray, PictureFacts>? {
        if (bytes.size <= MANY_BYTES) return bytes to facts
        val drawn = draw(bytes, facts) ?: return null
        val png = ByteArrayOutputStream().also { drawn.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return if (png.size < bytes.size) factsOf(png)?.let { png to it } else bytes to facts
    }

    private fun turn(orientation: Int): Matrix? = if (orientation == 1) null else Matrix().apply {
        when (orientation) {
            2 -> setScale(-1f, 1f)
            3 -> setRotate(180f)
            4 -> setScale(1f, -1f)
            5 -> { setRotate(90f); postScale(-1f, 1f) }
            6 -> setRotate(90f)
            7 -> { setRotate(-90f); postScale(-1f, 1f) }
            8 -> setRotate(-90f)
        }
    }

    private fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
    private fun ByteArray.u16(at: Int, little: Boolean = false) = if (little) u8(at) or (u8(at + 1) shl 8) else (u8(at) shl 8) or u8(at + 1)
    private fun ByteArray.u32(at: Int, little: Boolean = false): Long =
        if (little) u16(at, true).toLong() or (u16(at + 2, true).toLong() shl 16) else (u16(at).toLong() shl 16) or u16(at + 2).toLong()
    private fun ByteArray.says(at: Int, words: String) = at >= 0 && at + words.length <= size && words.indices.all { u8(at + it) == words[it].code }

    /** Chunk by chunk up to IEND. */
    private fun png(b: ByteArray): PictureFacts? {
        if (!b.says(0, "\u0089PNG\r\n\u001A\n") || !b.says(12, "IHDR")) return null
        var orientation = 1
        var at = 8
        while (at + 12 <= b.size) {
            val length = b.u32(at)
            val next = at + 12 + length
            if (next > b.size) return null
            // A capital first letter means it can't be drawn without this one, so it must have come whole.
            if (b.u8(at + 4) and 0x20 == 0) {
                val sum = CRC32().apply { update(b, at + 4, length.toInt() + 4) }
                if (sum.value != b.u32(next.toInt() - 4)) return null
            }
            if (b.says(at + 4, "eXIf")) orientation = orientation(b, at + 8, next.toInt() - 4)
            if (b.says(at + 4, "IEND")) return PictureFacts(side(b.u32(16)), side(b.u32(20)), next.toInt(), orientation)
            at = next.toInt()
        }
        return null
    }

    /** Segment by segment, so that what is inside one, such as a thumbnail, is never taken for the picture's own. */
    private fun jpeg(b: ByteArray): PictureFacts? {
        if (!b.says(0, "\u00FF\u00D8\u00FF")) return null
        var width = 0
        var height = 0
        var orientation: Int? = null
        var drawn = false
        var at = 2
        while (true) {
            // Image data holds FF only before 00 or a restart, and what is between two segments is skipped as a decoder does.
            while (b.u8(at) != 0xFF || b.u8(at + 1).let { it == 0 || it == 0xFF || it in 0xD0..0xD7 || it == 0x01 }) at++
            val marker = b.u8(at + 1)
            at += 2
            if (marker == 0xD9) return if (drawn) PictureFacts(width, height, at, orientation ?: 1) else null
            if (marker == 0xD8) return null
            val length = b.u16(at)
            if (length < 2 || at + length > b.size) return null
            when (marker) {
                0xDA -> drawn = true
                0xE1 -> if (orientation == null && b.says(at + 2, "Exif\u0000\u0000")) orientation = orientation(b, at + 8, at + length)
                in 0xC0..0xCF -> if (marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    height = b.u16(at + 3)
                    width = b.u16(at + 5)
                }
            }
            at += length
        }
    }

    /** By the length its header gives, and then chunk by chunk inside that. */
    private fun webp(b: ByteArray): PictureFacts? {
        if (!b.says(0, "RIFF") || !b.says(8, "WEBP")) return null
        val end = b.u32(4, little = true) + 8
        if (end > b.size) return null
        var size: Pair<Int, Int>? = null
        var orientation = 1
        var at = 12
        while (at + 8 <= end) {
            val data = at + 8
            val length = b.u32(at + 4, little = true)
            if (data + length > end) return null
            if (size == null) size = when {
                b.says(at, "VP8X") -> (b.u32(data + 4, true).toInt() and 0xFFFFFF) + 1 to (b.u32(data + 6, true) shr 8).toInt() + 1
                b.says(at, "VP8L") -> b.u32(data + 1, true).let { (it and 0x3FFF).toInt() + 1 to (it shr 14 and 0x3FFF).toInt() + 1 }
                b.says(at, "VP8 ") -> (b.u16(data + 6, true) and 0x3FFF) to (b.u16(data + 8, true) and 0x3FFF)
                else -> return null
            }
            if (b.says(at, "EXIF")) orientation = orientation(b, if (b.says(data, "Exif\u0000\u0000")) data + 6 else data, data + length.toInt())
            at = (data + length + (length and 1)).coerceAtMost(end).toInt()
        }
        return size?.let { (width, height) -> PictureFacts(width, height, end.toInt(), orientation) }
    }

    private fun side(value: Long) = value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** The orientation in the EXIF data from [start] up to [end], or 1 where it gives none that is right. */
    private fun orientation(b: ByteArray, start: Int, end: Int): Int = runCatching {
        val little = b.says(start, "II")
        if (!little && !b.says(start, "MM")) return 1
        val first = start + b.u32(start + 4, little)
        if (first + 2 > end) return 1
        val list = first.toInt()
        for (i in 0 until b.u16(list, little)) {
            val entry = list + 2 + 12 * i
            if (entry + 12 > end) return 1
            if (b.u16(entry, little) == 0x0112) return b.u16(entry + 8, little).takeIf { it in 1..8 } ?: 1
        }
        1
    }.getOrDefault(1)
}
