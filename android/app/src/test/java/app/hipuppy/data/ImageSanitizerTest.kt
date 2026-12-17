package app.hipuppy.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ImageSanitizerTest {

    private fun segment(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        val out = ByteArrayOutputStream()
        out.write(0xFF)
        out.write(marker)
        out.write((len shr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    @Test
    fun stripsExifGpsAndCommentSegmentsWhilePreservingImageData() {
        val jfifPayload = "JFIF\u0000\u0001\u0001\u0000\u0000\u0001\u0000\u0001\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val exifPayload = "Exif\u0000\u0000GPS_SECRET_LAT_39_7684_LON_86_1581_CAMERA_PIXEL".toByteArray(Charsets.UTF_8)
        val xmpPayload = "http://ns.adobe.com/xap/1.0/\u0000SECRET_XMP_TAG".toByteArray(Charsets.UTF_8)
        val commentPayload = "SECRET_JPEG_COMMENT".toByteArray(Charsets.UTF_8)
        val sofPayload = byteArrayOf(0x08, 0x00, 0x10, 0x00, 0x10, 0x01, 0x01, 0x11, 0x00)
        val scanData = byteArrayOf(0x00, 0x08, 0x01, 0x01, 0x00, 0x00, 0x3F, 0x00, 0x12, 0x34, 0x56, 0x78)

        val dirty = ByteArrayOutputStream().apply {
            // SOI
            write(0xFF); write(0xD8)
            // APP0 (JFIF - keep)
            write(segment(0xE0, jfifPayload))
            // APP1 (EXIF + GPS - strip!)
            write(segment(0xE1, exifPayload))
            // APP1 (XMP - strip!)
            write(segment(0xE1, xmpPayload))
            // APP2 (ICC - strip!)
            write(segment(0xE2, "ICC_PROFILE_SECRET".toByteArray()))
            // COM (comment - strip!)
            write(segment(0xFE, commentPayload))
            // SOF0 (frame header - keep)
            write(segment(0xC0, sofPayload))
            // SOS + entropy stream + EOI (keep)
            write(0xFF); write(0xDA)
            write(scanData)
            write(0xFF); write(0xD9)
        }.toByteArray()

        val clean = ImageSanitizer.stripJpegMetadata(dirty)
        val cleanText = String(clean, Charsets.ISO_8859_1)

        // Starts with SOI, ends with EOI
        assertEquals(0xFF, clean[0].toInt() and 0xFF)
        assertEquals(0xD8, clean[1].toInt() and 0xFF)
        assertEquals(0xFF, clean[clean.size - 2].toInt() and 0xFF)
        assertEquals(0xD9, clean[clean.size - 1].toInt() and 0xFF)

        // All EXIF / GPS / XMP / ICC / COM metadata stripped
        assertFalse(cleanText.contains("GPS_SECRET"))
        assertFalse(cleanText.contains("Exif"))
        assertFalse(cleanText.contains("SECRET_XMP_TAG"))
        assertFalse(cleanText.contains("ICC_PROFILE_SECRET"))
        assertFalse(cleanText.contains("SECRET_JPEG_COMMENT"))

        // JFIF, SOF0, SOS entropy stream intact
        assertTrue(cleanText.contains("JFIF"))
        val expectedClean = ByteArrayOutputStream().apply {
            write(0xFF); write(0xD8)
            write(segment(0xE0, jfifPayload))
            write(segment(0xC0, sofPayload))
            write(0xFF); write(0xDA)
            write(scanData)
            write(0xFF); write(0xD9)
        }.toByteArray()
        assertArrayEquals(expectedClean, clean)
    }

    @Test
    fun nonJpegBytesPassThroughUnchanged() {
        val raw = "not a jpeg".toByteArray()
        assertArrayEquals(raw, ImageSanitizer.stripJpegMetadata(raw))
    }
}
