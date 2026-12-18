import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

/// Strips EXIF/GPS/comment metadata and downscales/re-encodes proof photos via ImageIO
/// before encryption with `blobSeal`.
public enum ImageSanitizer {
    public static let maxDimension: Int = 2048
    public static let defaultQuality: CGFloat = 0.85

    /// Pure-Swift JPEG metadata stripper (defense-in-depth): removes APP1..APP15
    /// (EXIF, GPS, XMP, ICC, Adobe, IPTC) and COM (0xFE) comment segments while preserving
    /// SOI, APP0 (JFIF), quantization/Huffman/frame headers, entropy-coded image data, and EOI.
    public static func stripJpegMetadata(_ data: Data) -> Data {
        let bytes = Array(data)
        guard bytes.count >= 4, bytes[0] == 0xFF, bytes[1] == 0xD8 else {
            return data
        }

        var out: [UInt8] = []
        out.reserveCapacity(bytes.count)
        out.append(0xFF)
        out.append(0xD8)

        var pos = 2
        while pos < bytes.count {
            if bytes[pos] != 0xFF {
                out.append(contentsOf: bytes[pos...])
                break
            }
            while pos < bytes.count && bytes[pos] == 0xFF {
                pos += 1
            }
            if pos >= bytes.count { break }
            let marker = bytes[pos]
            pos += 1

            // End of Image
            if marker == 0xD9 {
                out.append(0xFF)
                out.append(0xD9)
                break
            }
            // Start of Scan: copy marker + remaining entropy-coded data verbatim through EOI
            if marker == 0xDA {
                out.append(0xFF)
                out.append(0xDA)
                out.append(contentsOf: bytes[pos...])
                break
            }
            // Standalone markers with no payload length (RST0..RST7, TEM)
            if (0xD0...0xD7).contains(marker) || marker == 0x01 {
                out.append(0xFF)
                out.append(marker)
                continue
            }
            if pos + 2 > bytes.count { break }
            let length = (Int(bytes[pos]) << 8) | Int(bytes[pos + 1])
            if length < 2 || pos + length > bytes.count { break }

            let isMetadataSegment = (0xE1...0xEF).contains(marker) || marker == 0xFE
            if !isMetadataSegment {
                out.append(0xFF)
                out.append(marker)
                out.append(contentsOf: bytes[pos..<(pos + length)])
            }
            pos += length
        }
        return Data(out)
    }

    /// Decodes raw image bytes via ImageIO, applies EXIF orientation transform, downscales so
    /// longest edge <= 2048px, re-encodes as fresh JPEG (q=0.85, fallback 0.72, 0.58) with NO
    /// metadata dictionary, runs `stripJpegMetadata`, and enforces `maxBytes`.
    public static func prepareProofPhoto(rawData: Data, maxBytes: UInt64) throws -> Data {
        guard let source = CGImageSourceCreateWithData(rawData as CFData, nil) else {
            throw CoreError.Malformed("Could not decode image")
        }

        let thumbOptions: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: maxDimension,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOptions as CFDictionary) else {
            throw CoreError.Malformed("Could not render thumbnail")
        }

        let qualities: [CGFloat] = [defaultQuality, 0.72, 0.58]
        for quality in qualities {
            guard let encoded = encodeJPEGWithoutMetadata(cgImage, quality: quality) else {
                continue
            }
            let clean = stripJpegMetadata(encoded)
            if UInt64(clean.count) <= maxBytes {
                return clean
            }
        }
        throw PhotoTooLargeError()
    }

    private static func encodeJPEGWithoutMetadata(_ image: CGImage, quality: CGFloat) -> Data? {
        let data = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(
            data as CFMutableData,
            UTType.jpeg.identifier as CFString,
            1,
            nil
        ) else {
            return nil
        }
        // Only pass compression quality: never carry forward EXIF, GPS, IPTC, or TIFF properties.
        let options: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: quality,
        ]
        CGImageDestinationAddImage(dest, image, options as CFDictionary)
        guard CGImageDestinationFinalize(dest) else {
            return nil
        }
        return data as Data
    }
}
