import CoreImage
import CoreImage.CIFilterBuiltins
import UIKit

/// Generates crisp QR code bitmaps for TOTP setup using CoreImage (`CIQRCodeGenerator`).
public enum QRCodeGenerator {
    public static func generate(from text: String, size: CGFloat = 240) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"

        guard let output = filter.outputImage else { return nil }
        let extent = output.extent.integral
        guard extent.width > 0, extent.height > 0 else { return nil }

        let scale = max(1, floor(size / max(extent.width, extent.height)))
        let scaled = output.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        let context = CIContext(options: [.useSoftwareRenderer: false])
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else {
            return nil
        }
        return UIImage(cgImage: cgImage)
    }
}
