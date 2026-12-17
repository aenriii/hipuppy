package app.hipuppy.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strips EXIF/GPS/comment metadata and resizes/re-encodes proof photos before encryption.
 */
object ImageSanitizer {
    const val MAX_DIMENSION = 2048
    const val DEFAULT_QUALITY = 85

    /**
     * Pure JVM function: removes all APP1..APP15 (EXIF, GPS, XMP, ICC, Adobe, IPTC)
     * and COM (0xFE) comment segments from a JPEG byte stream while preserving SOI, APP0 (JFIF),
     * quantization/Huffman/frame headers, entropy-coded image data, and EOI.
     */
    fun stripJpegMetadata(bytes: ByteArray): ByteArray {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
            return bytes
        }
        val out = ByteArrayOutputStream(bytes.size)
        out.write(0xFF)
        out.write(0xD8)

        var pos = 2
        while (pos < bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                // Unexpected byte outside marker; bail out safely with remaining data
                out.write(bytes, pos, bytes.size - pos)
                break
            }
            // Skip fill 0xFF bytes
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) {
                pos++
            }
            if (pos >= bytes.size) break
            val marker = bytes[pos].toInt() and 0xFF
            pos++

            // End of Image
            if (marker == 0xD9) {
                out.write(0xFF)
                out.write(0xD9)
                break
            }
            // Start of Scan: copy marker + remaining entropy-coded data verbatim through EOI
            if (marker == 0xDA) {
                out.write(0xFF)
                out.write(0xDA)
                out.write(bytes, pos, bytes.size - pos)
                break
            }
            // Standalone markers with no payload length (RST0..RST7, TEM)
            if (marker in 0xD0..0xD7 || marker == 0x01) {
                out.write(0xFF)
                out.write(marker)
                continue
            }
            if (pos + 2 > bytes.size) break
            val length = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            if (length < 2 || pos + length > bytes.size) break

            val isMetadataSegment = (marker in 0xE1..0xEF) || marker == 0xFE
            if (!isMetadataSegment) {
                out.write(0xFF)
                out.write(marker)
                out.write(bytes, pos, length)
            }
            pos += length
        }
        return out.toByteArray()
    }

    /**
     * Decodes [uri], applies EXIF orientation, downscales so the longest edge is <= 2048px,
     * re-encodes as fresh JPEG quality 85 (stripping all EXIF/GPS), runs [stripJpegMetadata],
     * and checks against [maxBytes].
     */
    fun prepareProofPhoto(context: Context, uri: Uri, maxBytes: Long): ByteArray {
        val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
            runCatching {
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val srcLongest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sampleSize = 1
        while (srcLongest / (sampleSize * 2) >= MAX_DIMENSION) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: throw IllegalArgumentException("Could not decode image")

        val oriented = applyOrientation(decoded, orientation)
        if (oriented !== decoded) decoded.recycle()

        val scaled = scaleDownIfNeeded(oriented, MAX_DIMENSION)
        if (scaled !== oriented) oriented.recycle()

        try {
            for (quality in intArrayOf(DEFAULT_QUALITY, 72, 58)) {
                val raw = ByteArrayOutputStream().use { baos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                    baos.toByteArray()
                }
                val clean = stripJpegMetadata(raw)
                if (clean.size.toLong() <= maxBytes) {
                    return clean
                }
            }
            throw PhotoTooLargeException()
        } finally {
            scaled.recycle()
        }
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longest.toFloat()
        val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
}

class PhotoTooLargeException : Exception("Photo exceeds maximum blob size")
