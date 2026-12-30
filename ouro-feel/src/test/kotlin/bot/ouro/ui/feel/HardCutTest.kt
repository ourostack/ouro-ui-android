package bot.ouro.ui.feel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HardCutTest {
    private val width = 100
    private val height = 100

    private fun color(value: Int) = (0xff shl 24) or (value shl 16) or (value shl 8) or value

    private fun picture(newAmount: Float = 0f, dark: Boolean = false): IntArray =
        IntArray(width * height) { p ->
            val x = p % width
            val y = p / width
            if (x !in 10 until 50 || y !in 10 until 50) color(if (dark) 10 else 245)
            else {
                val old = if ((x / 4 + y / 4) % 2 == 0) 30 else 100
                val new = if ((x / 4 + y / 4) % 2 == 0) 150 else 230
                color((old + (new - old) * newAmount).toInt())
            }
        }

    private fun film(
        things: (Int) -> List<PictureThing> = { emptyList() },
        at: (Int) -> IntArray,
    ): List<PictureFrame> = (0..20).map { PictureFrame(it * 50L, at(it), things(it)) }

    private fun cuts(frames: List<PictureFrame>) = judgePictures(width, height, 400f, 400f, 160_000f, frames).cuts

    @Test fun `a held picture replaced in one frame is a cut`() {
        val result = cuts(film { picture(if (it < 4) 0f else 1f) })
        assertEquals(listOf(PictureCut(4, 40f, 40f, 200f, 200f)), result)
    }

    @Test fun `a fade at each common duration is not a cut`() {
        for (duration in listOf(150, 250, 600)) {
            val result = cuts(film { n -> picture(((n * 50 - 200).toFloat() / duration).coerceIn(0f, 1f)) })
            assertTrue("fade $duration: $result", result.isEmpty())
        }
    }

    @Test fun `thin words do not become pictures`() {
        val result = cuts(film { n ->
            IntArray(width * height) { p ->
                val x = p % width
                val y = p / width
                if (n >= 4 && x in 10 until 70 && y in 10 until 50 && (x % 5 == 0 || y % 8 == 0)) color(0)
                else color(245)
            }
        })
        assertTrue(result.isEmpty())
    }

    @Test fun `selection and tab changes are not cuts`() {
        val card = PictureThing("card", 40f, 40f, 200f, 200f)
        val result = cuts(film(
            at = { picture(if (it < 4) 0f else 1f) },
            things = { listOf(card.copy(choice = if (it >= 4) Choice.On else Choice.Off)) },
        ))
        assertTrue(result.isEmpty())
        val tab = PictureThing("tab", 0f, 360f, 80f, 400f, tab = true)
        assertTrue(cuts(film(
            at = { picture(if (it < 4) 0f else 1f) },
            things = { listOf(tab.copy(choice = if (it >= 4) Choice.On else Choice.Off)) },
        )).isEmpty())
    }

    @Test fun `a changed page is not a cut but renamed things in place are kept`() {
        val before = listOf(
            PictureThing("one", 0f, 0f, 30f, 30f),
            PictureThing("two", 250f, 0f, 300f, 30f),
        )
        val away = listOf(PictureThing("else", 100f, 300f, 140f, 350f))
        val renamed = before.map { it.copy(key = it.key + " new") }
        fun result(after: List<PictureThing>) = cuts(film(
            at = { picture(if (it < 4) 0f else 1f) },
            things = { if (it < 4) before else after },
        ))
        assertTrue(result(away).isEmpty())
        assertEquals(1, result(renamed).size)
    }

    @Test fun `a photo arriving on a blank and most of the screen changing pass`() {
        val blank = picture().also { image ->
            for (y in 10 until 50) for (x in 10 until 50) image[y * width + x] = color(20)
        }
        assertTrue(cuts(film { if (it < 4) blank else picture(1f) }).isEmpty())
        assertTrue(cuts(film { n ->
            IntArray(width * height) { p ->
                val shade = if ((p % width / 4 + p / width / 4) % 2 == 0) 30 else 100
                color(shade + if (n < 4) 0 else 120)
            }
        }).isEmpty())
    }

    @Test fun `most of the screen is measured against the screen, not what was captured`() {
        val alone = film { n ->
            IntArray(width * height) { p ->
                color((if ((p % width / 4 + p / width / 4) % 2 == 0) 30 else 100) + if (n < 4) 0 else 120)
            }
        }
        assertEquals(1, judgePictures(width, height, 200f, 200f, 320_000f, alone).cuts.size)
        assertTrue(judgePictures(width, height, 200f, 200f, 40_000f, alone).cuts.isEmpty())
    }

    @Test fun `only a change that could be a picture counts as one changing`() {
        fun changed(at: (Int) -> IntArray) = judgePictures(width, height, 400f, 400f, 160_000f, film(at = at)).pictureChanged
        fun square(side: Int, varied: Boolean): (Int) -> IntArray = { n ->
            IntArray(width * height) { p ->
                val x = p % width
                val y = p / width
                color(if (n < 4 || x >= side || y >= side) 245 else if (varied && (x / 4 + y / 4) % 2 == 0) 100 else 150)
            }
        }
        assertEquals(true, changed(square(20, varied = true)))
        assertEquals(false, changed(square(18, varied = true)))
        assertEquals(false, changed(square(40, varied = false)))
    }

    /** A 90 by 50 card on a grey screen, around a 40 by 40 photo. */
    private fun card(dark: Boolean, photo: Float): IntArray {
        val shown = picture(photo)
        return IntArray(width * height) { p ->
            val x = p % width
            val y = p / width
            if (x in 10 until 50 && y in 10 until 50) shown[p]
            else color(if (x !in 5 until 95 || y !in 5 until 55) 128 else if (dark) 20 else 250)
        }
    }

    @Test fun `a card turning dark or light around a photo passes, unless the photo is replaced too`() {
        for (toDark in listOf(true, false)) {
            fun turned(replaced: Boolean) = cuts(film { n ->
                card(dark = (n >= 4) == toDark, photo = if (replaced && n >= 4) 1f else 0f)
            })
            assertTrue("to dark: $toDark", turned(replaced = false).isEmpty())
            assertEquals("to dark: $toDark", 1, turned(replaced = true).size)
        }
    }

    @Test fun `a ripple over a picture hides no cut and is none itself`() {
        fun rippled(n: Int, amount: Float) = picture(amount).also { image ->
            val alpha = when (n) { 4 -> 0.12f; 5 -> 0.08f; 6 -> 0.04f; else -> 0f }
            for (y in 10 until 50) for (x in 10 until 50) {
                val p = y * width + x
                image[p] = color(((image[p] and 255) * (1 - alpha)).toInt())
            }
        }
        assertEquals(1, cuts(film { rippled(it, if (it < 4) 0f else 1f) }).size)
        assertTrue(cuts(film { rippled(it, 1f) }).isEmpty())
        assertTrue(cuts(film { rippled(it, ((it - 3) / 5f).coerceIn(0f, 1f)) }).isEmpty())
    }

    private fun rgb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b

    /** A 160 dp picture with something in its middle, on white. */
    private fun scene(backdrop: Int, subject: Int, tint: Float = 0f) = IntArray(width * height) { p ->
        val x = p % width
        val y = p / width
        val color = if (x in 20 until 40 && y in 20 until 40) subject else backdrop
        fun tinted(shift: Int) = ((color shr shift and 255) * (1 - tint)).toInt()
        if (x in 10 until 50 && y in 10 until 50) rgb(tinted(16), tinted(8), tinted(0)) else color(255)
    }

    @Test fun `a ripple hides no cut between pale pictures`() {
        fun shown(n: Int, tint: Float) =
            if (n < 4) scene(rgb(250, 225, 185), rgb(180, 150, 120)) else scene(rgb(185, 225, 250), rgb(120, 150, 185), tint)
        assertEquals(1, cuts(film { shown(it, 0f) }).size)
        assertEquals(1, cuts(film { shown(it, if (it in 5..8) 0.1f else 0f) }).size)
    }

    @Test fun `a tinted card turning dark or light around a photo passes`() {
        val surfaces = listOf(
            rgb(234, 221, 255) to rgb(79, 55, 139),
            rgb(232, 222, 248) to rgb(74, 68, 88),
            rgb(255, 216, 228) to rgb(99, 59, 72),
            rgb(255, 255, 255) to rgb(51, 65, 85),
        )
        for ((light, dark) in surfaces) for ((one, other) in listOf(light to dark, dark to light)) {
            val frames = film { scene(if (it < 4) one else other, rgb(136, 159, 42)) }
            val film = judgePictures(width, height, 400f, 400f, 160_000f, frames)
            assertTrue("$one to $other", film.cuts.isEmpty())
            assertEquals("$one to $other", false, film.pictureChanged)
        }
    }

    @Test fun `another page under a bar that stays passes, and new words on the same page do not`() {
        fun thing(name: String, left: Float, top: Float, right: Float, id: Int) = PictureThing(name, left, top, right, top + 24, id = id)
        val bar = listOf(thing("Menu", 0f, 0f, 30f, 1), thing("Search", 300f, 0f, 330f, 2), thing("Account", 350f, 0f, 380f, 3))
        val photo = PictureThing("Milo", 40f, 40f, 200f, 200f, id = 5)
        val list = bar + listOf(thing("Pets", 40f, 0f, 90f, 4), photo, thing("Milo", 40f, 210f, 80f, 6), thing("Cat", 40f, 240f, 70f, 7))
        val title = thing("Milo the cat", 40f, 0f, 160f, 4)
        val detail = bar + listOf(title, photo.copy(id = 15), thing("Three years old", 210f, 60f, 350f, 16))
        assertTrue(pageCuts(list, detail).isEmpty())
        assertTrue(pageCuts(list - bar.last(), detail - bar.last()).isEmpty())

        val next = bar + listOf(title, photo.copy(key = "Bella"), thing("Bella", 40f, 210f, 90f, 6), thing("Old English Sheepdog", 40f, 240f, 220f, 7))
        assertEquals(1, pageCuts(list, next).size)
        assertEquals("one caption fewer", 1, pageCuts(list, next.dropLast(1)).size)
    }

    @Test fun `a small page opening passes, and a button giving way to another hides no cut`() {
        fun thing(name: String, left: Float, top: Float, id: Int) = PictureThing(name, left, top, left + 40, top + 24, id = id)
        fun bar(title: String, first: String = "Menu") = listOf(thing(first, 0f, 0f, 1), thing(title, 50f, 0f, 2), thing("Search", 350f, 0f, 3))
        val photo = PictureThing("Photo", 40f, 40f, 200f, 200f, id = 5)
        val list = bar("Pets") + photo + thing("Milo", 40f, 210f, 6)
        val opened = listOf(photo.copy(id = 15), thing("Three years old", 210f, 60f, 16))
        assertTrue(pageCuts(list, bar("Milo") + opened).isEmpty())
        assertTrue(pageCuts(list, bar("Milo", first = "Back") + opened).isEmpty())

        val next = thing("Next", 300f, 300f, 7)
        val previous = thing("Previous", 40f, 300f, 8)
        for (around in listOf(bar("Pets"), bar("Pets") + photo, listOf(photo))) {
            assertEquals("$around", 1, pageCuts(around + next, around + previous).size)
        }
    }

    @Test fun `a change the clock partly skipped is not certain`() {
        val frames = film { picture(if (it < 4) 0f else 1f) }
        val skipped = frames.mapIndexed { i, frame -> if (i < 4) frame else frame.copy(millis = frame.millis + 14) }
        assertEquals(listOf(false), cuts(skipped).map { it.sure })
    }

    private fun pageCuts(before: List<PictureThing>, after: List<PictureThing>) = cuts(film(
        at = { picture(if (it < 4) 0f else 1f) },
        things = { if (it < 4) before else after },
    ))

    @Test fun `another page passes whatever its tabs are called and however much is out of view`() {
        fun row(name: String, top: Float, id: Int) = PictureThing(name, 40f, top, 200f, top + 20, id = id)
        val photo = PictureThing("photo", 40f, 40f, 200f, 200f, id = 1)
        val labels = (0..4).map { PictureThing("Tab $it", it * 80f, 370f, it * 80f + 60, 390f, tab = true, id = 100 + it) }
        val list = listOf(photo, row("a", 210f, 2), row("b", 240f, 3), row("c", 270f, 4))
        val detail = listOf(photo.copy(id = 11), PictureThing("title", 210f, 40f, 380f, 80f, id = 12))
        assertTrue(pageCuts(list + labels, detail + labels).isEmpty())

        fun hidden(name: String, id: Int) = PictureThing(name, 0f, 0f, 0f, 0f, id = id)
        assertTrue(pageCuts(list + (0..7).map { hidden("row $it", 20 + it) }, detail + hidden("more", 40)).isEmpty())
    }

    @Test fun `new captions of any length do not make it another page`() {
        fun caption(name: String, top: Float, width: Float, id: Int) = PictureThing(name, 40f, top, 40 + width, top + 20, id = id)
        val photo = PictureThing("Rex", 40f, 40f, 200f, 200f, id = 1)
        val before = listOf(photo, caption("Rex", 210f, 30f, 2), caption("Pug", 230f, 30f, 3), caption("2", 250f, 10f, 4))
        val after = listOf(photo.copy(key = "Bartholomew"), caption("Bartholomew", 210f, 120f, 2),
            caption("Old English Sheepdog", 230f, 200f, 3), caption("Eleven", 270f, 60f, 4))
        assertEquals(1, pageCuts(before, after).size)
    }

    @Test fun `every change of choice may change at once`() {
        val card = PictureThing("card", 40f, 40f, 200f, 200f)
        for (one in Choice.entries) for (other in Choice.entries) {
            assertEquals("$one to $other", if (one == other) 1 else 0,
                pageCuts(listOf(card.copy(choice = one)), listOf(card.copy(choice = other))).size)
        }
    }

    @Test fun `dark surroundings do not hide a cut`() {
        assertEquals(1, cuts(film { picture(if (it < 4) 0f else 1f, dark = true) }).size)
    }

    @Test fun `a press returning within 600ms is not a cut`() {
        assertTrue(cuts(film { picture(if (it in 4..15) 1f else 0f) }).isEmpty())
        assertEquals(2, cuts(film { picture(if (it in 4..16) 1f else 0f) }).size)
    }

    @Test fun `moving edge passes but two consecutive halves are cuts`() {
        fun stepped(steps: Int): List<PictureFrame> = film { n ->
            val image = IntArray(width * height) { color(245) }
            for (y in 10 until 50) for (x in 10 until 90) {
                val segment = (x - 10) * steps / 80
                val shade = if ((x / 4 + y / 4) % 2 == 0) 30 else 100
                image[y * width + x] = color(shade + if (n >= 4 + segment) 120 else 0)
            }
            image
        }
        assertTrue(cuts(stepped(3)).isEmpty())
        assertEquals(2, cuts(stepped(2)).size)
    }

    @Test fun `a frame that keeps changing or only changes alpha is not a cut`() {
        assertTrue(cuts(film { n ->
            val amount = when {
                n < 4 -> 0f
                n < 6 -> 0.6f
                else -> (0.6f + (n - 5) * 0.05f).coerceAtMost(1f)
            }
            picture(amount)
        }).isEmpty())
        assertTrue(cuts(film { n ->
            picture().map { if (n < 4) it else it and 0x00ffffff }.toIntArray()
        }).isEmpty())
    }

    @Test fun `insufficient timing and malformed input cannot establish a cut`() {
        val good = film { picture(if (it < 4) 0f else 1f) }
        val sparse = good.mapIndexed { i, frame -> frame.copy(millis = i * 100L) }
        assertEquals(listOf(false), cuts(sparse).map { it.sure })
        assertTrue(cuts(good.dropLast(1) + good.last().copy(pixels = intArrayOf())).isEmpty())
        assertTrue(cuts(good.reversed()).isEmpty())
        assertTrue(judgePictures(0, 100, 400f, 400f, 160_000f, good).cuts.isEmpty())
        assertTrue(judgePictures(100, 100, Float.NaN, 400f, 160_000f, good).cuts.isEmpty())
    }
}
