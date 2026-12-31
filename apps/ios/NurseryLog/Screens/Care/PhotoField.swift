import AVFoundation
import NurseryLogCore
import PhotosUI
import SwiftUI

/// A picture on its way into the form. Choosing the same one again starts a new preparation.
struct PhotoSource: Equatable {
    enum Picture {
        case library(PhotosPickerItem)
        case camera(UIImage)
    }

    private let id = UUID()
    let picture: Picture

    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
}

/// The photo of an entry: a preview with Remove, or a button that takes or chooses one.
struct PhotoField: View {
    static let cameraIsOff = "Camera access is off. Allow it in Settings or choose a photo."

    @Environment(Session.self) private var session
    @State private var choosesPhoto = false
    @State private var takesPhoto = false
    let entry: Entry?
    @Binding var photo: PhotoChange
    /// The picture being prepared. Saving has to wait until this is nil again.
    @Binding var source: PhotoSource?
    let onFailure: (String) -> Void

    var body: some View {
        VStack(spacing: Spacing.controls) {
            if source != nil {
                progress
            } else if photo == .remove || photo == .keep && entry?.hasPhoto != true {
                addButton
            } else {
                picture
                Button("Remove photo", icon: .x) { photo = entry?.hasPhoto == true ? .remove : .keep }.buttonStyle(.compact(.secondary))
            }
        }
        .frame(maxWidth: .infinity)
        .photosPicker(
            isPresented: $choosesPhoto, selection: Binding { nil } set: { source = $0.map { PhotoSource(picture: .library($0)) } },
            matching: .images, preferredItemEncoding: .current)
        .fullScreenCover(isPresented: $takesPhoto) {
            Camera { picture in
                takesPhoto = false
                source = picture.map { PhotoSource(picture: .camera($0)) }
            }
            .ignoresSafeArea()
        }
        // Otherwise the keyboard comes back afterwards, over the photo.
        .onChange(of: choosesPhoto || takesPhoto) { dismissKeyboard() }
        // Closing the form or cancelling the photo cancels this.
        .task(id: source) { await prepare() }
    }

    @ViewBuilder private var addButton: some View {
        let label = IconLabel("Add a photo", icon: .camera, size: 20)
        Group {
            if UIImagePickerController.isSourceTypeAvailable(.camera) {
                Menu {
                    Button("Take a photo", systemImage: "camera") { Task { await openCamera() } }
                    Button("Choose a photo", systemImage: "photo.on.rectangle") { choosesPhoto = true }
                } label: {
                    label
                }
                .menuStyle(.button)
            } else {
                Button { choosesPhoto = true } label: { label }
            }
        }
        .buttonStyle(.secondary)
    }

    @ViewBuilder private var progress: some View {
        placeholder {
            VStack(spacing: Spacing.controls) {
                ProgressView().accessibilityHidden(true)
                Text("Preparing photo…")
            }
            .padding(Spacing.controls)
        }
        Button("Cancel photo", icon: .x) { source = nil }.buttonStyle(.compact(.secondary))
    }

    private func placeholder(@ViewBuilder _ content: () -> some View) -> some View {
        content()
            .foregroundStyle(Palette.muted)
            .frame(maxWidth: .infinity, minHeight: 160)
            .background(Palette.soft, in: .rect(cornerRadius: Radius.photo))
    }

    private var picture: some View {
        PhotoLoader(key: photo, maxPixels: 1200) {
            switch photo {
            case .keep: if let entry { try await session.photo(for: entry) } else { nil }
            case .remove: nil
            case .replace(let jpeg): jpeg
            }
        } content: { image in
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .clipShape(.rect(cornerRadius: Radius.photo))
                    .frame(maxHeight: 340)
                    .accessibilityLabel("Attached photo")
            } else {
                placeholder { Glyph(.image, size: 32) }
                    .accessibilityElement()
                    .accessibilityLabel("Attached photo, not loaded yet")
            }
        }
    }

    private func openCamera() async {
        takesPhoto = await AVCaptureDevice.requestAccess(for: .video)
        if !takesPhoto { onFailure(Self.cameraIsOff) }
    }

    private func prepare() async {
        guard let source else { return }
        AccessibilityNotification.Announcement("Preparing photo…").post()
        let result: Result<Data, any Error>
        do {
            switch source.picture {
            case .library(let item):
                guard let chosen = try await item.loadTransferable(type: ChosenPhoto.self) else { throw PhotoCodec.unusable }
                result = .success(chosen.jpeg)
            case .camera(let picture):
                result = .success(try await PhotoCodec.jpeg(from: picture))
            }
        } catch {
            result = .failure(error)
        }
        // Cancelling clears the source before this task hears about it, and by then another picture can be on its way.
        guard self.source == source, !Task.isCancelled else { return }
        self.source = nil
        switch result {
        case .success(let jpeg):
            photo = .replace(jpeg)
            AccessibilityNotification.Announcement("Photo added").post()
        case .failure(let error):
            onFailure((error as? UserError ?? PhotoCodec.unusable).message)
        }
    }
}

/// A library photo, redrawn straight from the picker's file.
private struct ChosenPhoto: Transferable {
    let jpeg: Data

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .image) { ChosenPhoto(jpeg: try PhotoCodec.jpeg(from: $0.file)) }
    }
}

private struct Camera: UIViewControllerRepresentable {
    /// Receives nil when the person cancels.
    let onFinish: (UIImage?) -> Void

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let camera = UIImagePickerController()
        camera.sourceType = .camera
        camera.delegate = context.coordinator
        return camera
    }

    func updateUIViewController(_ camera: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onFinish: onFinish) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        private let onFinish: (UIImage?) -> Void

        init(onFinish: @escaping (UIImage?) -> Void) { self.onFinish = onFinish }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            onFinish(info[.originalImage] as? UIImage)
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { onFinish(nil) }
    }
}
