package bot.ouro.ui.hx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.OuroScreenRules
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures made here, and the bytes of each kind of file. */
internal object PictureFiles {
    const val PAPER = "#f4e6d0"
    private const val RED = 0xFFFF0000.toInt()
    private const val BLUE = 0xFF0000FF.toInt()

    fun bytes(kind: Bitmap.CompressFormat, width: Int, height: Int, draw: Canvas.() -> Unit): ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Canvas(it).draw() }.compress(kind, 95, out)
    }.toByteArray()

    fun png(color: Int = RED, width: Int = 40, height: Int = 40) = bytes(Bitmap.CompressFormat.PNG, width, height) { drawColor(color) }

    /** Red on its left half and blue on its right. */
    fun halves(kind: Bitmap.CompressFormat) = bytes(kind, 80, 40) {
        drawColor(RED)
        drawRect(40f, 0f, 80f, 40f, Paint().apply { color = BLUE })
    }

    /** The colours of [turned]'s corners before it is turned: the top left, the top right, the bottom left and the bottom right. */
    val corners = listOf(RED, BLUE, 0xFF00FF00.toInt(), 0xFF000000.toInt())

    /** A JPEG of four colours with EXIF data that turns it, and a whole small JPEG inside that. */
    fun turned(orientation: Int): ByteArray {
        val jpeg = bytes(Bitmap.CompressFormat.JPEG, 80, 40) {
            corners.forEachIndexed { i, its -> drawRect(40f * (i % 2), 20f * (i / 2), 40f * (i % 2) + 40, 20f * (i / 2) + 20, Paint().apply { color = its }) }
        }
        val small = bytes(Bitmap.CompressFormat.JPEG, 8, 8) { drawColor(BLUE) }
        val exif = "Exif\u0000\u0000MM\u0000*".toByteArray(Charsets.ISO_8859_1) +
            ByteBuffer.allocate(22).putInt(8).putShort(1).putShort(0x0112).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0).putInt(0).array() + small
        return jpeg.copyOf(2) + ByteBuffer.allocate(4).putShort(0xFFE1.toShort()).putShort((exif.size + 2).toShort()).array() + exif + jpeg.drop(2)
    }

    /** A small picture with a megabyte and more of something else in it. */
    fun stuffed(): ByteArray {
        val png = png()
        val chunk = "teXt".toByteArray() + ByteArray(1_500_000)
        val sum = CRC32().apply { update(chunk) }.value.toInt()
        return png.copyOf(33) + ByteBuffer.allocate(4).putInt(1_500_000).array() + chunk + ByteBuffer.allocate(4).putInt(sum).array() + png.drop(33)
    }

    /** A sticker and a drawing, read already, and nothing under any other path. */
    val ready: OuroPictures by lazy {
        val files = mapOf(
            "sticker.png" to bytes(Bitmap.CompressFormat.PNG, 240, 160) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                drawOval(0f, 0f, 240f, 160f, paint.apply { color = 0xFF2E9E5B.toInt() })
                for (x in listOf(75f, 165f)) {
                    drawCircle(x, 60f, 26f, paint.apply { color = 0xFFFFFFFF.toInt() })
                    drawCircle(x, 60f, 11f, paint.apply { color = 0xFF111111.toInt() })
                }
            },
            "drawing.png" to bytes(Bitmap.CompressFormat.PNG, 300, 300) {
                drawPath(
                    Path().apply { moveTo(40f, 220f); cubicTo(70f, 20f, 130f, 20f, 150f, 150f); cubicTo(170f, 280f, 230f, 280f, 260f, 80f) },
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2B2118.toInt(); style = Paint.Style.STROKE; strokeWidth = 18f; strokeCap = Paint.Cap.ROUND },
                )
            },
        )
        OuroPictures(files::get).also { pictures -> runBlocking { files.keys.forEach { pictures.at(it).look() } } }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-mdpi")
class OuroPictureTest {
    @get:Rule val rule = createComposeRule()
    private val files = ConcurrentHashMap<String, ByteArray>()
    private val reads = AtomicInteger()
    private val pictures = OuroPictures { path -> files[path].also { reads.incrementAndGet() } }
    private val red = Color.Red.toArgb()
    private val blue = Color.Blue.toArgb()

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) = mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
    private fun text(id: String) = node(id, "Text", mapOf("text" to "Words $id"))
    private fun picture(id: String = "sam", vararg more: Pair<String, Any?>) =
        node(id, "Screen.Picture", mapOf("label" to "A drawing from Sam", "file" to "a.png", "emoji" to "\uD83D\uDC40") + more)

    private fun draw(textSize: Float = 1f, dark: Boolean = false, content: @Composable () -> Unit) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, textSize), LocalOuroPictures provides pictures) {
            OuroTheme(dark = dark, increasedContrast = false) { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
        }
    }
    private fun screen(textSize: Float = 1f, dark: Boolean = false, tree: () -> Any?) = draw(textSize, dark) {
        OuroScreen(OuroScreenRules.screenCatalog(), tree(), onEvent = {}, onProblems = { assertEquals(emptyList<Any>(), it) })
    }

    private fun at(id: String): Rect = rule.onNodeWithTag("screen.$id", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun everywhere(): Map<String, Rect> = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
        .fetchSemanticsNodes().associate { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }

    private fun shot(): Bitmap = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
    private fun pixel(box: Rect, x: Float = 0.5f, y: Float = 0.5f) = shot().getPixel((box.left + box.width * x).toInt(), (box.top + box.height * y).toInt())
    private fun near(one: Int, other: Int) = (0..24 step 8).all { abs((one shr it and 0xFF) - (other shr it and 0xFF)) < 24 }
    private fun square(id: String = "sam") = shot().let { all -> at(id).let { Bitmap.createBitmap(all, it.left.toInt(), it.top.toInt(), it.width.toInt(), it.height.toInt()) } }

    private fun save(bytes: ByteArray, path: String = "a.png") {
        files[path] = bytes
        pictures.saved(path)
    }

    /** Saves it and waits until the kit has looked at it. */
    private fun saveAndLook(bytes: ByteArray) {
        val before = reads.get()
        save(bytes)
        rule.waitUntil(10_000) { rule.waitForIdle(); reads.get() > before }
        runBlocking { pictures.at("a.png").look() }
        rule.waitForIdle()
    }
    private fun untilItShows(color: Int, id: String = "sam") = rule.waitUntil(10_000) { near(pixel(at(id)), color) }

    @Test
    fun core_cases_are_one_image_with_its_name_that_takes_no_focus_and_an_emoji_with_nothing_behind_it() {
        val cases = ((ComposedJson.parse(File("../vendor/core/components/picture.spec.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("waiting", "waiting-with-paper"), cases.map { it["id"] })
        var case by mutableStateOf(cases[0])
        draw { (case["props"] as Map<*, *>).let { OuroPicture(it["label"] as String, it["file"] as String, it["emoji"] as String, paper = it["paper"] as? String) } }
        val looks = cases.map {
            case = it
            rule.waitForIdle()
            val agent = it["agent"] as Map<*, *>
            val image = rule.onNodeWithContentDescription(agent["name"] as String).fetchSemanticsNode()
            assertEquals(Role.Image, image.config[SemanticsProperties.Role])
            assertEquals("nothing else is read", setOf(SemanticsProperties.Role, SemanticsProperties.ContentDescription), image.config.map { had -> had.key }.toSet())
            rule.onAllNodes(isFocusable()).fetchSemanticsNodes().let { stops -> assertEquals((it["focusOrder"] as List<*>).size, stops.size) }
            shot()
        }
        assertTrue("no paper behind the emoji", looks[0].sameAs(looks[1]))
    }

    @Test
    fun a_picture_saved_later_takes_the_emojis_place_and_nothing_moves() {
        val tree = node("all", "Stack", emptyMap(),
            node("line", "Stack", mapOf("direction" to "horizontal"), text("before"), picture(), text("after")),
            node("row", "Screen.Item", mapOf("title" to "Sam", "media" to "media"), picture("media")),
            text("below"),
        )
        screen { tree }
        rule.waitForIdle()
        val before = everywhere()
        assertTrue("sam" in before.keys.joinToString())
        save(PictureFiles.png())
        untilItShows(red)
        untilItShows(red, "media")
        assertEquals(before, everywhere())
    }

    @Test
    fun a_path_keeps_the_first_picture_it_could_show_until_the_file_is_deleted() {
        var shown by mutableStateOf(true)
        screen { if (shown) picture() else text("other") }
        save(PictureFiles.png())
        untilItShows(red)
        val reading = reads.get()
        save(PictureFiles.png(blue))
        rule.waitForIdle()
        shown = false
        rule.waitForIdle()
        shown = true
        rule.waitForIdle()
        assertTrue("it is there at once", near(pixel(at("sam")), red))
        assertEquals("the later one isn't read", reading, reads.get())

        files.remove("a.png")
        pictures.deleted("a.png")
        rule.waitUntil(10_000) { !near(pixel(at("sam")), red) }
        save(PictureFiles.png(blue))
        untilItShows(blue)

        files["a.png"] = PictureFiles.png()
        pictures.forget()
        untilItShows(red)
    }

    @Test
    fun a_small_picture_in_a_large_file_is_kept_without_the_rest() {
        files["a.png"] = PictureFiles.stuffed()
        screen { picture() }
        untilItShows(red)
        assertTrue(pictures.at("a.png").kept!!.bytes.size < 10_000)
    }

    @Test
    fun what_cant_be_shown_leaves_the_emoji_until_a_picture_that_can_is_saved() {
        screen { picture() }
        rule.waitForIdle()
        val emoji = square()
        val formats = listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP_LOSSY, Bitmap.CompressFormat.WEBP_LOSSLESS)
        val whole = formats.map(PictureFiles::halves)
        val bad = whole.map { it.copyOf(it.size - 1) } + whole.map { it.copyOf(it.size / 2) } + listOf(
            PictureFiles.png(width = 1025), PictureFiles.png(height = 1025),
            "GIF89a and the rest of it".toByteArray(), "<svg/>".toByteArray(), ByteArray(0),
            PictureFiles.turned(1).let { it.copyOf(it.size - 2) },
            // Its size says it is small, and its sum doesn't agree.
            PictureFiles.png(width = 1025).also { it[18] = 0; it[19] = 9 },
        )
        for ((i, bytes) in bad.withIndex()) {
            assertNull("$i", PictureBytes.factsOf(bytes))
            saveAndLook(bytes)
            assertTrue("$i shows the emoji", emoji.sameAs(square()))
        }
        for (bytes in whole + listOf(PictureFiles.png(width = 1024, height = 1024))) assertNotNull(PictureBytes.factsOf(bytes))
        save(PictureFiles.png())
        untilItShows(red)
    }

    @Test
    fun each_kind_of_file_is_drawn_whole_and_in_the_middle_by_its_bytes_alone() {
        var path by mutableStateOf("0.txt")
        val formats = listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP_LOSSY, Bitmap.CompressFormat.WEBP_LOSSLESS)
        formats.forEachIndexed { i, kind -> files["$i.txt"] = PictureFiles.halves(kind) + "more".toByteArray() }
        screen { node("row", "Screen.Item", mapOf("title" to "Sam", "media" to "sam", "mediaSize" to "lg"), picture("sam", "file" to path)) }
        for (i in formats.indices) {
            path = "$i.txt"
            rule.waitForIdle()
            val box = at("sam")
            assertEquals(112f, box.width, 0f)
            assertEquals(112f, box.height, 0f)
            rule.waitUntil("${formats[i]}", 10_000) { near(pixel(box, 0.03f), red) }
            assertTrue("${formats[i]} to its right edge", near(pixel(box, 0.97f), blue))
            // Twice as wide as it is high, so nothing is in the upper and lower quarters.
            val behind = pixel(box, 0.5f, 0.05f)
            assertTrue("${formats[i]} isn't stretched", !near(behind, red) && !near(behind, blue))
            assertTrue(near(pixel(box, 0.1f, 0.3f), red) && near(pixel(box, 0.1f, 0.7f), red))
        }
    }

    @Test
    fun a_jpeg_is_turned_as_it_says_whatever_is_inside_it_or_after_its_end() {
        var path by mutableStateOf("1")
        for (i in 1..8) files["$i"] = PictureFiles.turned(i) + byteArrayOf(0, 1, 2)
        draw { Box { OuroPicture("A drawing from Sam", path, "\uD83D\uDC40", Modifier.fillMaxSize()) } }
        // EXIF's own table: which corner of what is saved comes at the top left, the top right, the bottom left and the bottom right.
        val turns = listOf("0123", "1032", "3210", "2301", "0213", "2031", "3120", "1302")
        val box = Rect(0f, (891 - 411) / 2f, 411f, (891 + 411) / 2f)
        for (i in 1..8) {
            path = "$i"
            val (x, y) = if (i < 5) 0.1f to 0.35f else 0.35f to 0.1f
            rule.waitUntil("orientation $i", 10_000) {
                val drawn = listOf(pixel(box, x, y), pixel(box, 1 - x, y), pixel(box, x, 1 - y), pixel(box, 1 - x, 1 - y))
                drawn.zip(turns[i - 1].map { PictureFiles.corners[it.digitToInt()] }).all { (one, other) -> near(one, other) }
            }
        }
    }

    @Test
    fun paper_fills_the_square_behind_a_picture_and_is_the_same_in_the_dark() {
        files["a.png"] = PictureFiles.bytes(Bitmap.CompressFormat.PNG, 40, 40) {}
        screen(dark = true) { node("row", "Screen.Item", mapOf("title" to "Sam", "media" to "sam", "mediaSize" to "lg"), picture("sam", "paper" to PictureFiles.PAPER)) }
        rule.waitUntil(10_000) { near(pixel(at("sam")), 0xFFF4E6D0.toInt()) }
        val box = at("sam")
        assertTrue("to its edge", near(pixel(box, 0.5f, 0.01f), 0xFFF4E6D0.toInt()))
        assertTrue("its corners are round", !near(pixel(box, 0.02f, 0.02f), 0xFFF4E6D0.toInt()))
    }

    @Test
    fun a_row_doesnt_round_the_corners_of_a_picture() {
        files["a.png"] = PictureFiles.png()
        screen { node("row", "Screen.Item", mapOf("title" to "Sam", "media" to "sam", "mediaSize" to "sm"), picture()) }
        untilItShows(red)
        assertTrue(near(pixel(at("sam"), 0.02f, 0.02f), red))
    }

    @Test
    fun it_is_26_beside_words_level_with_them_and_grows_with_them_up_to_an_icon_tile() {
        val tree = node("all", "Stack", emptyMap(),
            node("line", "Stack", mapOf("direction" to "horizontal"), picture(), text("after")),
            node("row", "Screen.Item", mapOf("title" to "Sam", "media" to "tile", "mediaSize" to "icon"), picture("tile")),
        )
        var textSize by mutableStateOf(1f)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, textSize)) {
                OuroTheme(dark = false, increasedContrast = false) { OuroScreen(OuroScreenRules.screenCatalog(), tree, onEvent = {}) }
            }
        }
        for (size in listOf(1f, 1.3f, 2f)) {
            textSize = size
            // Android makes large text grow less than small text, and a picture goes by the size of the body text, 16.
            val side = 26f * with(Density(1f, size)) { 16.sp.toPx() } / 16
            val tile = side.coerceAtMost(40f)
            rule.waitForIdle()
            assertEquals(side, at("sam").width, 1f)
            assertEquals(side, at("sam").height, 1f)
            assertEquals("level with the words", at("after").center.y, at("sam").center.y, 1f)
            assertEquals("in the tile", tile, at("tile").width, 1f)
        }
    }

    @Test
    fun a_reactions_picture_is_36_in_its_target_and_the_ring_shows_it() {
        files["a.png"] = PictureFiles.png()
        screen {
            node("ring", "Screen.ReactionRing", mapOf("label" to "React", "open" to true), node("yours", "Screen.Reaction", mapOf("label" to "Your drawing", "emoji" to "\uD83D\uDC40", "picture" to "a.png", "paper" to PictureFiles.PAPER)))
        }
        fun target() = rule.onNodeWithContentDescription("Your drawing")
        rule.waitUntil(10_000) { target().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false).let { near(it.getPixel(it.width / 2, it.height / 2), red) } }
        val drawn = target().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        assertEquals(50, drawn.width)
        assertEquals(36, (0 until 50).count { near(drawn.getPixel(it, 25), red) })
    }
}
