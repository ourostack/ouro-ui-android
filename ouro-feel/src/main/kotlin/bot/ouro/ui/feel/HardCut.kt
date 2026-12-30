package bot.ouro.ui.feel

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class PictureFrame(
    val millis: Long,
    val pixels: IntArray,
    val things: List<PictureThing> = emptyList(),
)

internal data class PictureThing(
    val key: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val choice: Choice = Choice.Off,
    /** A tab, or something inside one, such as its label. */
    val tab: Boolean = false,
    /** Stays the same while Compose keeps the element, whatever it shows. */
    val id: Int? = null,
    /** False for an element that is only here so that a selection on it can be seen. */
    val named: Boolean = true,
)

internal enum class Choice { Off, On, Partly }

internal data class PictureCut(
    val frame: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** False when the frames around it are too far apart to rule out a movement nobody saw. */
    val sure: Boolean = true,
)

internal class PictureFilm(val cuts: List<PictureCut>, val pictureChanged: Boolean)

/** [widthDp] and [heightDp] are what the frames cover. [screenDp] is the area of the screen they are on, which can be larger. */
internal fun judgePictures(
    width: Int,
    height: Int,
    widthDp: Float,
    heightDp: Float,
    screenDp: Float,
    frames: List<PictureFrame>,
): PictureFilm {
    if (width < 3 || height < 3 || width.toLong() * height > Int.MAX_VALUE ||
        !widthDp.isFinite() || !heightDp.isFinite() || widthDp <= 0f || heightDp <= 0f || !screenDp.isFinite() ||
        frames.size < 3 || frames.any { it.pixels.size != width * height } ||
        frames.zipWithNext().any { (a, b) -> a.millis >= b.millis }
    ) return PictureFilm(emptyList(), pictureChanged = false)
    val classifier = PictureCutClassifier(width, height, widthDp, heightDp, screenDp, frames)
    return PictureFilm(classifier.find(), classifier.pictureChanged())
}

private val CHANNELS = intArrayOf(16, 8, 0)

private class PictureCutClassifier(
    private val width: Int,
    private val height: Int,
    widthDp: Float,
    heightDp: Float,
    private val screenDp: Float,
    private val frames: List<PictureFrame>,
) {
    private val cellX = widthDp / width
    private val cellY = heightDp / height
    private val area = cellX.toDouble() * cellY

    private data class Part(
        val pixels: IntArray,
        val minX: Int,
        val minY: Int,
        val maxX: Int,
        val maxY: Int,
    )

    /** [area] is what the whole change covers, in dp². [parts] leaves out surfaces that turned dark or light. */
    private class Change(val area: Double, val parts: List<Part>)

    private fun gap(a: Int, b: Int) = frames[b].millis.toDouble() - frames[a].millis.toDouble()

    private fun distance(a: Int, b: Int): Int =
        max(abs((a shr 16 and 255) - (b shr 16 and 255)),
            max(abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255))))

    private fun different(a: Int, b: Int, limit: Int): Boolean = distance(a, b) > limit

    /**
     * Whether [other] is still [reference], for a pixel that changed at frame [i]. A fade goes on in the direction of
     * the change. A ripple mostly tints it in another, and that hides nothing.
     */
    private fun held(i: Int, pixel: Int, reference: Int, other: Int): Boolean {
        if (!different(reference, other, 12)) return true
        val before = frames[i - 1].pixels[pixel]
        val after = frames[i].pixels[pixel]
        var along = 0.0
        var length = 0.0
        for (shift in CHANNELS) {
            val step = (after shr shift and 255) - (before shr shift and 255)
            along += step * ((other shr shift and 255) - (reference shr shift and 255))
            length += step * step
        }
        if (length == 0.0) return false
        val share = along / length
        return abs(share) <= 0.3 && CHANNELS.all { shift ->
            val step = (after shr shift and 255) - (before shr shift and 255)
            abs((other shr shift and 255) - (reference shr shift and 255) - share * step) <= 32
        }
    }

    /** Whether anything that could be judged as a picture was ever other than it was at the start. */
    fun pictureChanged(): Boolean {
        val first = frames.first().pixels
        return frames.drop(1).any { frame ->
            val mask = BooleanArray(first.size) { different(first[it], frame.pixels[it], 24) }
            solid(withoutSurfaces(mask, first, frame.pixels)).any {
                isBigEnough(it) && (isPicture(first, it) || isPicture(frame.pixels, it))
            }
        }
    }

    private fun isBigEnough(part: Part) =
        part.pixels.size * area >= 3200 && boxWidth(part) >= 80 && boxHeight(part) >= 80

    /** Leaves out flat surfaces that went from light to dark or back, as dark mode does, so what they surround is judged alone. */
    private fun withoutSurfaces(mask: BooleanArray, before: IntArray, after: IntArray): BooleanArray {
        fun brightness(color: Int) = ((color shr 16 and 255) * 30 + (color shr 8 and 255) * 59 + (color and 255) * 11) / 100
        fun light(color: Int) = brightness(color) >= 190
        fun dark(color: Int) = brightness(color) <= 96
        fun bin(color: Int) = ((color shr 21 and 7) * 8 + (color shr 13 and 7)) * 8 + (color shr 5 and 7)
        val rest = mask.copyOf()
        while (true) {
            val turned = rest.indices.filter {
                rest[it] && (light(before[it]) && dark(after[it]) || dark(before[it]) && light(after[it]))
            }.groupBy { bin(before[it]) * 512 + bin(after[it]) }.values.maxByOrNull { it.size } ?: return rest
            if (turned.size * 2 < rest.count { it }) return rest
            turned.forEach { rest[it] = false }
        }
    }

    fun find(): List<PictureCut> {
        val changes = mutableMapOf<Int, Change>()
        for (i in 1 until frames.lastIndex) {
            // A film that begins during a fade could show only its last step.
            if (gap(0, i - 1) < 100) continue
            val before = frames[i - 1].pixels
            val after = frames[i].pixels
            val mask = BooleanArray(before.size) { different(before[it], after[it], 24) }
            if (mask.count { it } * area < 1600) continue

            fun keep(j: Int, reference: IntArray) {
                val other = frames[j].pixels
                for (p in mask.indices) {
                    if (mask[p] && !held(i, p, reference[p], other[p])) mask[p] = false
                }
            }
            for (j in i - 2 downTo 0) {
                if (j == i - 2 || gap(j, i - 1) <= 100) keep(j, before) else break
            }
            for (j in i + 1..frames.lastIndex) {
                if (j == i + 1 || gap(i, j) <= 100) keep(j, after) else break
            }
            if (mask.count { it } * area < 1600) continue
            changes[i] = Change(
                solid(mask).sumOf { boxWidth(it).toDouble() * boxHeight(it) },
                solid(withoutSurfaces(mask, before, after)),
            )
        }

        val result = mutableListOf<PictureCut>()
        val parts = changes.mapValues { it.value.parts }
        for ((i, change) in changes) {
            if (change.area >= 0.6 * screenDp || anotherPage(i)) continue
            val sure = gap(i - 1, i) <= 50 && gap(i - 2, i - 1) <= 120 && gap(i, i + 1) <= 120
            for (part in change.parts) {
                if (!isBigEnough(part) ||
                    !isPicture(frames[i - 1].pixels, part) || !isPicture(frames[i].pixels, part) ||
                    !isKept(part, i) || isEdge(part, i, parts) || selectionChanged(part, i) || smallPageOpened(part, i)
                ) continue
                result.add(PictureCut(i, part.minX * cellX, part.minY * cellY,
                    (part.maxX + 1) * cellX, (part.maxY + 1) * cellY, sure))
            }
        }
        return result
    }

    private fun boxWidth(part: Part) = (part.maxX - part.minX + 1) * cellX
    private fun boxHeight(part: Part) = (part.maxY - part.minY + 1) * cellY

    private fun solid(mask: BooleanArray): List<Part> {
        val core = BooleanArray(mask.size)
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            var all = true
            for (dy in -1..1) for (dx in -1..1) {
                if (!mask[(y + dy) * width + x + dx]) all = false
            }
            core[y * width + x] = all
        }
        val result = mutableListOf<Part>()
        val queue = IntArray(mask.size)
        for (start in core.indices) {
            if (!core[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            core[start] = false
            var minX = width
            var minY = height
            var maxX = 0
            var maxY = 0
            while (head < tail) {
                val p = queue[head++]
                val x = p % width
                val y = p / width
                minX = min(minX, x - 1)
                minY = min(minY, y - 1)
                maxX = max(maxX, x + 1)
                maxY = max(maxY, y + 1)
                for (next in intArrayOf(p - 1, p + 1, p - width, p + width)) {
                    if (next in core.indices && core[next]) {
                        core[next] = false
                        queue[tail++] = next
                    }
                }
            }
            result.add(Part(queue.copyOf(tail), minX, minY, maxX, maxY))
        }
        return result
    }

    private fun isPicture(pixels: IntArray, part: Part): Boolean {
        val first = IntArray(height) { width }
        val last = IntArray(height) { -1 }
        for (p in part.pixels) {
            val y = p / width
            first[y] = min(first[y], p % width)
            last[y] = max(last[y], p % width)
        }
        val counts = IntArray(512)
        val reds = LongArray(512)
        val greens = LongArray(512)
        val blues = LongArray(512)
        for (y in 0 until height) for (x in first[y]..last[y]) {
            val color = pixels[y * width + x]
            val r = color shr 16 and 255
            val g = color shr 8 and 255
            val b = color and 255
            val bin = (r / 32 * 8 + g / 32) * 8 + b / 32
            counts[bin]++
            reds[bin] += r
            greens[bin] += g
            blues[bin] += b
        }
        val dominant = counts.indices.maxByOrNull { counts[it] } ?: return false
        val n = counts[dominant]
        if (n == 0) return false
        val r = (reds[dominant] / n).toInt()
        val g = (greens[dominant] / n).toInt()
        val b = (blues[dominant] / n).toInt()
        val color = (r shl 16) or (g shl 8) or b
        var total = 0
        var varied = 0
        for (y in 0 until height) for (x in first[y]..last[y]) {
            total++
            if (different(pixels[y * width + x], color, 48)) varied++
        }
        return varied * 10L >= total
    }

    private fun isKept(part: Part, i: Int): Boolean {
        fun same(a: Int, b: Int): Double =
            part.pixels.count { held(i, it, frames[a].pixels[it], frames[b].pixels[it]) }.toDouble() / part.pixels.size

        var last = i
        for (j in i + 1..frames.lastIndex) {
            if (gap(i, j) > 600) break
            if (same(j, i - 1) >= 0.8) return false
            last = j
        }
        for (j in i - 1 downTo 0) {
            if (gap(j, i) > 600) break
            if (same(j, i) >= 0.8) return false
            // The original frame can precede the start of the press by one sample.
            if (j > 0 && same(j - 1, i) >= 0.8) return false
        }
        return same(last, i) >= 0.5
    }

    private fun isEdge(part: Part, i: Int, parts: Map<Int, List<Part>>): Boolean {
        fun beside(one: Part, at: Int, skip: Int): List<Pair<Int, Part>> =
            parts.flatMap { (j, others) ->
                if (j == at || j == skip || abs(frames[j].millis.toDouble() - frames[at].millis.toDouble()) > 160) {
                    emptyList()
                } else {
                    others.filter { it.pixels.size.toLong() * 4 >= one.pixels.size && touches(one, it) }.map { j to it }
                }
            }
        val neighbors = beside(part, i, i)
        return neighbors.map { it.first }.distinct().size >= 2 ||
            neighbors.any { (j, other) -> beside(other, j, i).isNotEmpty() }
    }

    private fun touches(a: Part, b: Part): Boolean {
        if (a.minX > b.maxX + 3 || a.maxX < b.minX - 3 ||
            a.minY > b.maxY + 3 || a.maxY < b.minY - 3
        ) return false
        val present = BooleanArray(width * height)
        for (p in a.pixels) present[p] = true
        for (p in b.pixels) {
            val x = p % width
            val y = p / width
            for (yy in max(0, y - 3)..min(height - 1, y + 3)) {
                for (xx in max(0, x - 3)..min(width - 1, x + 3)) {
                    if (present[yy * width + xx]) return true
                }
            }
        }
        return false
    }

    private fun distance(a: PictureThing, b: PictureThing): Float =
        max(max(abs(a.left - b.left), abs(a.top - b.top)),
            max(abs(a.right - b.right), abs(a.bottom - b.bottom)))

    private fun sameThing(a: PictureThing, b: PictureThing) = a.key == b.key || a.id != null && a.id == b.id

    /** Something scrolled out of view has no size, and all of those would seem to be in one place. */
    private fun samePlace(a: PictureThing, b: PictureThing) =
        a.right > a.left && a.bottom > a.top && distance(a, b) <= if (a.key == b.key) 8f else 2f

    /** New words in the place of old ones start where those did, but can be longer. */
    private fun sameCorner(a: PictureThing, b: PictureThing) =
        a.right > a.left && b.right > b.left && abs(a.left - b.left) <= 2 && abs(a.top - b.top) <= 2

    private fun anotherPage(i: Int): Boolean {
        val before = frames[i - 1].things
        val after = frames[i].things
        if (before.filter { it.tab && it.choice == Choice.On }.map { it.key } !=
            after.filter { it.tab && it.choice == Choice.On }.map { it.key }
        ) return true
        val page = before.filter { it.named && !it.tab }
        val later = after.filter { it.named && !it.tab }
        fun same(one: PictureThing, other: PictureThing) = one.id != null && one.id == other.id
        return page.size > 1 && page.count { one -> later.any { same(one, it) || samePlace(one, it) } } * 2 < page.size
    }

    /** Another page under a bar that stays, or with little on it. Whether Compose kept the picture itself says most. */
    private fun smallPageOpened(part: Part, i: Int): Boolean {
        val page = frames[i - 1].things.filter { it.named && !it.tab }
        val later = frames[i].things.filter { it.named && !it.tab }
        fun same(one: PictureThing, other: PictureThing) = one.id != null && one.id == other.id
        val picture = page.filter { it.id != null && covers(it, part) }.minByOrNull { (it.right - it.left) * (it.bottom - it.top) }
        if (picture != null && later.any { same(picture, it) }) return false

        // A bar that stays can outnumber the page under it, so what didn't change at all has no say here.
        fun stands(one: PictureThing, others: List<PictureThing>) = others.any { same(one, it) || samePlace(one, it) || sameCorner(one, it) }
        val gone = page.count { !stands(it, later) }
        val come = later.count { !stands(it, page) }
        val altered = page.count { one -> later.any { same(one, it) && (one.key != it.key || distance(one, it) > 8) } }
        if (gone == 0 || come == 0) return false
        // Without a picture to go by, one button giving way to another is not a page.
        return picture != null || gone + come > max(2, 2 * altered)
    }

    /** Whether the middle of [part] is on [thing], and [thing] isn't so large that it says little about it. */
    private fun covers(thing: PictureThing, part: Part): Boolean {
        val left = part.minX * cellX
        val top = part.minY * cellY
        val right = (part.maxX + 1) * cellX
        val bottom = (part.maxY + 1) * cellY
        val middleX = (left + right) / 2
        val middleY = (top + bottom) / 2
        val size = (right - left) * (bottom - top)
        val thingArea = (thing.right - thing.left) * (thing.bottom - thing.top)
        return middleX >= thing.left && middleX <= thing.right && middleY >= thing.top && middleY <= thing.bottom &&
            thingArea > 0 && thingArea <= 4 * size
    }

    private fun selectionChanged(part: Part, i: Int): Boolean = frames[i - 1].things.any { one ->
        covers(one, part) && frames[i].things.any {
            sameThing(one, it) && one.choice != it.choice && distance(one, it) <= 8
        }
    }
}
