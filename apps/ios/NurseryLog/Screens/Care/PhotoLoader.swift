import NurseryLogCore
import SwiftUI

/// Loads the photo that belongs to `key` once it is on screen, and never shows one loaded for an earlier key.
/// A failed load runs again after reconnecting.
struct PhotoLoader<Key: Equatable, Content: View>: View {
    private struct Attempt: Equatable {
        let key: Key
        let connected: Bool
        let isVisible: Bool
    }

    @Environment(Session.self) private var session
    @State private var isVisible = false
    @State private var loaded: (key: Key, image: UIImage)?
    let key: Key
    let maxPixels: CGFloat
    /// For the rows of a long list. The view must keep its size without the image, or the page moves.
    var freesOffScreen = false
    let jpeg: () async throws -> Data?
    @ViewBuilder let content: (UIImage?) -> Content

    var body: some View {
        content(loaded?.key == key ? loaded?.image : nil)
            .onScrollVisibilityChange(threshold: 0.01) { isVisible = $0 }
            .task(id: Attempt(key: key, connected: session.connected, isVisible: isVisible)) {
                if !isVisible && freesOffScreen { loaded = nil }
                guard isVisible, loaded?.key != key, let jpeg = try? await jpeg(),
                      let image = await PhotoCodec.image(from: jpeg, maxPixels: maxPixels), !Task.isCancelled else { return }
                loaded = (key, image)
            }
    }
}
