// The idea board's pictures: a photo the person adds, drawn again without what a phone writes into it, and the drawings the
// app's store gives.
package bot.ouro.ui.hx.ideas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

private const val LONGEST = 1600

/**
 * A picture drawn again as a plain JPEG, at most 1600 pixels on its long side. Only the pixels are kept, so the place, date
 * and camera a phone writes into a photo don't go with it. It throws when [file] isn't a picture this device can open.
 */
internal fun ideaPhoto(file: ByteArray): IdeaPhoto {
    val picture = ideaPicture(file, LONGEST)
    // A JPEG has no clear pixels, and they would come out black.
    val onWhite = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
    Canvas(onWhite).run {
        drawColor(Color.WHITE)
        drawBitmap(picture, 0f, 0f, null)
    }
    val jpeg = ByteArrayOutputStream()
    if (!onWhite.compress(Bitmap.CompressFormat.JPEG, 80, jpeg)) throw IOException("The picture didn't encode.")
    return IdeaPhoto(jpeg.toByteArray())
}

/** The picture in [file] the right way up, at most [longest] pixels on its long side. It throws when there is none. */
internal fun ideaPicture(file: ByteArray, longest: Int = 2400): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(file))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (width, height) = fitted(info.size.width, info.size.height, longest)
            decoder.setTargetSize(width, height)
        }
    }
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(file, 0, file.size, size)
    val long = max(size.outWidth, size.outHeight)
    if (long <= 0) throw IOException("That isn't a picture this device can open.")
    val near = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(max(1, long / longest)) }
    val picture = BitmapFactory.decodeByteArray(file, 0, file.size, near) ?: throw IOException("That picture didn't open.")
    val (width, height) = fitted(picture.width, picture.height, longest)
    val turned = turn(file).apply { preScale(width / picture.width.toFloat(), height / picture.height.toFloat()) }
    return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, turned, true)
}

private fun fitted(width: Int, height: Int, longest: Int): Pair<Int, Int> {
    val scale = minOf(1f, longest / max(width, height).toFloat())
    return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
}

/** How a photo is turned and flipped to stand the right way up, which Android's older decoder leaves to its caller. */
private fun turn(file: ByteArray) = Matrix().apply {
    val way = try {
        ExifInterface(ByteArrayInputStream(file)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    when (way) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL, ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
    }
    when (way) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSVERSE -> postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE -> postRotate(270f)
    }
}
