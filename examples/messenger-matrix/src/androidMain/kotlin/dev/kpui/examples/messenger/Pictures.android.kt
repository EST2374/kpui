package dev.kpui.examples.messenger

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import dev.kpui.Image
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

internal actual suspend fun readPicture(bytes: ByteArray, width: Int, height: Int): Image? {
    val options = BitmapFactory.Options()
    options.inJustDecodeBounds = true
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth.toLong() * options.outHeight > MOST_PIXELS) return null
    val turned = turn(bytes)
    // How it lies in the file, which is not how it was held.
    val sideways = turned.sideways
    val wide = if (sideways) height else width
    val high = if (sideways) width else height
    var sample = 1
    while (options.outWidth / (sample * 2) >= wide && options.outHeight / (sample * 2) >= high) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    // The file that is made of it doesn't say what its colours mean.
    if (Build.VERSION.SDK_INT >= 26) options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    val read = try {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    } catch (_: OutOfMemoryError) {
        return null
    }
    val part = minOf(1f, max(wide.toFloat() / read.width, high.toFloat() / read.height))
    val matrix = Matrix(turned.matrix)
    matrix.preScale(part, part)
    val bitmap = if (matrix.isIdentity) read else Bitmap.createBitmap(read, 0, 0, read.width, read.height, matrix, true)
    return Image(bitmap.width, bitmap.height, bitmap)
}

private class Turn(val matrix: Matrix, val sideways: Boolean)

private fun turn(bytes: ByteArray): Turn {
    val said = try {
        ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val matrix = Matrix()
    val degrees = when (said) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270f
        else -> 0f
    }
    matrix.postRotate(degrees)
    when (said) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL, ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
    }
    return Turn(matrix, sideways = degrees == 90f || degrees == 270f)
}

internal actual suspend fun writePicture(image: Image, side: Int, exact: Boolean): Encoded {
    val whole = image.platformImage as Bitmap
    val part = side.toFloat() / max(whole.width, whole.height)
    val small = if (part < 1f) Bitmap.createScaledBitmap(whole, max(1, (whole.width * part).roundToInt()), max(1, (whole.height * part).roundToInt()), true) else whole
    val png = exact || whole.hasAlpha()
    val out = ByteArrayOutputStream()
    small.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, QUALITY, out)
    return Encoded(out.toByteArray(), if (png) "image/png" else "image/jpeg", small.width, small.height)
}

private const val QUALITY = 86
