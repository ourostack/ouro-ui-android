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
        val card = PictureThing("card", 40f, 40f, 200f, 200f, selected = false)
        val result = cuts(film(
            at = { picture(if (it < 4) 0f else 1f) },
            things = { listOf(card.copy(selected = it >= 4)) },
        ))
        assertTrue(result.isEmpty())
        val tab = PictureThing("tab", 0f, 360f, 80f, 400f, selected = false, tab = true)
        assertTrue(cuts(film(
            at = { picture(if (it < 4) 0f else 1f) },
            things = { listOf(tab.copy(selected = it >= 4)) },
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

    @Test fun `only a change as big as a button counts as a picture changing`() {
        fun changed(side: Int) = judgePictures(width, height, 400f, 400f, 160_000f, film { n ->
            IntArray(width * height) { p -> color(if (n >= 4 && p % width < side && p / width < side) 0 else 245) }
        }).pictureChanged
        assertEquals(false, changed(9))
        assertEquals(true, changed(10))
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
