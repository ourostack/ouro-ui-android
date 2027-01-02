package bot.ouro.ui.hx

import android.util.LruCache
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.sp
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Where [OuroPicture] and [OuroReaction] get the pictures an app saved, by path. [read] gives the bytes saved under a path,
 * or null when there are none; it isn't called on the main thread. Tell it of each file that is [saved] or [deleted], in the order it happened.
 *
 * A path's first picture that can be shown is kept for as long as this is, so keep one for each place the app saves files in.
 * An `OuroAppScreen` has one of its own. Anywhere else, provide yours as [LocalOuroPictures].
 */
@Stable
class OuroPictures(private val read: (path: String) -> ByteArray?) {
    /** A picture's own bytes, without what came after its end. Two are never equal, so that a path's next picture is drawn. */
    internal class Kept(val bytes: ByteArray, val facts: PictureFacts)

    /** One path that something has drawn. */
    internal inner class Place(private val path: String) {
        var kept by mutableStateOf<Kept?>(null)
            private set

        /** Goes up with each save and delete that could change what is shown, so that whoever shows this looks again. */
        var news by mutableIntStateOf(0)
            private set
        private var deletes = 0
        private val looking = Mutex()

        suspend fun look() = withContext(few) {
            looking.withLock {
                val before = synchronized(this@Place) { if (kept != null) return@withLock else deletes }
                val found = find(path) ?: return@withLock
                synchronized(this@Place) { if (deletes == before) kept = found }
            }
        }

        fun saved() = synchronized(this) { if (kept == null) news++ }

        fun deleted() = synchronized(this) {
            deletes++
            kept = null
            news++
        }
    }

    // A picture can take 4 MB besides its file while it is read, so a long list of them is read two at a time.
    private val few = Dispatchers.IO.limitedParallelism(2)

    private val places = HashMap<String, Place>()

    /** The newest drawn. Of the rest only the bytes stay, which are far fewer. */
    private val drawn = object : LruCache<Kept, ImageBitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: Kept, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount / 1024 + 1
    }

    /** Call it after each save of a file, whether or not it is a picture. */
    fun saved(path: String) { synchronized(places) { places[path] }?.saved() }

    /** Call it after each delete of a file, whether or not it is a picture. */
    fun deleted(path: String) { synchronized(places) { places[path] }?.deleted() }

    /** Call it when any file may have been saved or deleted unseen, such as by another process. What is shown is read again. */
    fun forget() { synchronized(places) { places.values.toList() }.forEach { it.deleted() } }

    internal fun at(path: String): Place = synchronized(places) { places.getOrPut(path) { Place(path) } }

    internal fun imageOf(kept: Kept): ImageBitmap? = drawn.get(kept) ?: try {
        PictureBytes.draw(kept.bytes, kept.facts)?.asImageBitmap()?.also { drawn.put(kept, it) }
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun find(path: String): Kept? = try {
        val bytes = read(path)
        val facts = bytes?.let(PictureBytes::factsOf)
        if (facts == null) null
        else PictureBytes.small(if (facts.end == bytes.size) bytes else bytes.copyOf(facts.end), facts)?.let { (few, its) -> Kept(few, its) }?.takeIf { imageOf(it) != null }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}

/** The files [OuroPicture] and [OuroReaction] look in. With none, an emoji shows for every picture. */
val LocalOuroPictures = staticCompositionLocalOf<OuroPictures?> { null }

/** The size of text around an icon tile, which has none of its own: a picture in one grows with it until it fills the tile. */
internal val LocalOuroTextDensity = staticCompositionLocalOf<Density?> { null }

/** A row's place for a picture, which rounds the corners of anything but an [OuroPicture], as that one is always whole. */
internal class OuroMediaPlace {
    var whole by mutableStateOf(false)
}
internal val LocalOuroMediaPlace = staticCompositionLocalOf<OuroMediaPlace?> { null }

/** The picture saved under [path], looked for again after each save until there is one. */
@Composable
internal fun savedPicture(path: String?): ImageBitmap? {
    val pictures = LocalOuroPictures.current
    if (pictures == null || path == null) return null
    val place = remember(pictures, path) { pictures.at(path) }
    val kept = place.kept
    LaunchedEffect(place, place.news) { place.look() }
    return remember(pictures, kept) { kept?.let(pictures::imageOf) }
}

/** [image] whole and in the middle, over its [paper]. */
internal fun DrawScope.drawPicture(image: ImageBitmap, paper: String?) {
    if (paper != null) drawRoundRect(OuroFillColors.color(paper), cornerRadius = CornerRadius(size.minDimension / 5))
    val scale = min(size.width / image.width, size.height / image.height)
    val fits = IntSize((image.width * scale).roundToInt().coerceAtLeast(1), (image.height * scale).roundToInt().coerceAtLeast(1))
    val at = IntOffset(((size.width - fits.width) / 2).roundToInt(), ((size.height - fits.height) / 2).roundToInt())
    drawImage(image, dstOffset = at, dstSize = fits, filterQuality = FilterQuality.Medium)
}

/**
 * A small picture from the app's own files, such as a sticker or a drawing somebody sent. [file] is the path it was saved
 * under, which [LocalOuroPictures] looks up. Until it is there, and whenever it can't be shown, [emoji] shows in the same
 * square. It can be a PNG, a JPEG or a WebP, 1024 pixels a side at most. A new picture needs a new path.
 *
 * [label] is only spoken. [paper] is a colour behind the picture, as `#` and six hex digits, the same in light and dark.
 *
 * It is 26 dp and grows with the text. A [modifier] that sets both its width and its height sizes it instead, such as `Modifier.fillMaxSize()` in
 * an [OuroItem]'s media.
 */
@Composable
fun OuroPicture(label: String, file: String, emoji: String, modifier: Modifier = Modifier, paper: String? = null) {
    OuroNamed("OuroPicture", label)
    val image = savedPicture(file)
    val media = LocalOuroMediaPlace.current
    DisposableEffect(media) {
        media?.whole = true
        onDispose { media?.whole = false }
    }
    val around = LocalOuroTextDensity.current ?: LocalDensity.current
    val side = with(around) { 26.dp * (16.sp.toPx() / 16.dp.toPx()) }
    val words = rememberTextMeasurer()
    val ink = LocalOuroContentColor.current.let { if (it.isSpecified) it else Ouro.look.colors.foreground }
    Box(
        modifier
            .layout { measurable, room ->
                val sized = room.hasFixedWidth && room.hasFixedHeight
                val square = (if (sized) Int.MAX_VALUE else side.roundToPx()).coerceAtMost(min(room.maxWidth, room.maxHeight))
                val placed = measurable.measure(Constraints.fixed(square, square))
                // In a place wider than it needs it stays at the start, as words do.
                layout(room.constrainWidth(square), room.constrainHeight(square)) {
                    placed.placeRelative(if (sized) (room.maxWidth - square) / 2 else 0, if (sized) (room.maxHeight - square) / 2 else 0)
                }
            }
            .semantics { role = Role.Image; contentDescription = label }
            .then(
                if (image != null) Modifier.drawBehind { drawPicture(image, paper) }
                else Modifier.drawWithCache {
                    if (size.minDimension < 1) return@drawWithCache onDrawBehind {}
                    fun at(size: Float) = words.measure(emoji, TextStyle(color = ink, fontSize = size.toSp()), softWrap = false, maxLines = 1, density = this)
                    val full = at(size.minDimension)
                    val drawn = at(size.minDimension * min(size.width / full.size.width, size.height / full.size.height))
                    onDrawBehind { drawText(drawn, topLeft = Offset((size.width - drawn.size.width) / 2, (size.height - drawn.size.height) / 2)) }
                },
            ),
    )
}
