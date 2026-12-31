import ImageIO
import NurseryLogCore
import UIKit

/// Prepares photos for the journal and decodes them at the size they are shown.
enum PhotoCodec {
    static let unusable = UserError("Couldn’t prepare this photo. Try a smaller JPEG or PNG.")

    /// ImageIO scales while it decodes, so a huge original never fills memory.
    static func jpeg(from file: URL) throws -> Data {
        guard let photo = CGImageSourceCreateWithURL(file as CFURL, nil).flatMap({ scaled($0, maxPixels: 1800) }) else { throw unusable }
        return try encode(UIImage(cgImage: photo))
    }

    @concurrent static func jpeg(from picture: UIImage) async throws -> Data { try encode(picture) }

    @concurrent static func image(from jpeg: Data, maxPixels: CGFloat) async -> UIImage? {
        CGImageSourceCreateWithData(jpeg as CFData, nil).flatMap { scaled($0, maxPixels: maxPixels) }.map { UIImage(cgImage: $0) }
    }

    /// Redraws a photo upright, at most 1800 px, on white and without the original's metadata.
    private static func encode(_ photo: UIImage) throws -> Data {
        let (width, height) = (photo.size.width * photo.scale, photo.size.height * photo.scale)
        guard width > 0, height > 0 else { throw unusable }
        let scale = min(1, 1800 / max(width, height))
        let frame = CGRect(x: 0, y: 0, width: (width * scale).rounded(), height: (height * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        format.preferredRange = .standard
        let jpeg = UIGraphicsImageRenderer(size: frame.size, format: format).jpegData(withCompressionQuality: 0.84) { context in
            UIColor.white.setFill()
            context.fill(frame)
            photo.draw(in: frame)
        }
        guard !jpeg.isEmpty, jpeg.count <= EntryLimits.maxPhotoBytes else { throw unusable }
        return jpeg
    }

    private static func scaled(_ source: CGImageSource, maxPixels: CGFloat) -> CGImage? {
        CGImageSourceCreateThumbnailAtIndex(source, CGImageSourceGetPrimaryImageIndex(source), [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixels,
            kCGImageSourceShouldCacheImmediately: true,
        ] as CFDictionary)
    }
}
