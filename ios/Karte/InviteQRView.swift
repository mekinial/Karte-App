import CoreImage.CIFilterBuiltins
import SwiftUI

/// A QR code people at a meet can scan to open it.
struct InviteQRView: View {
    let link: String

    var body: some View {
        if let image = Self.qrImage(for: link) {
            Image(uiImage: image)
                .interpolation(.none) // keep the squares sharp
                .resizable()
                .scaledToFit()
                .frame(width: 200, height: 200)
                .accessibilityLabel("QR code for \(link)")
        } else {
            Text(link).font(.caption)
        }
    }

    private static func qrImage(for text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let cgImage = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}
