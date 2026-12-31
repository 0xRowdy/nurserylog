import AVFoundation
import NurseryLogCore
import PhotosUI
import SwiftUI
import Vision

/// Reads a pairing QR code from the camera or a picture. Images stay on this phone.
struct ScanStep: View {
    @Environment(\.scenePhase) private var scenePhase
    @Binding var error: String
    let onRead: (ScannedPairing) -> Void
    let onManual: () -> Void
    @State private var camera: QRCamera?
    @State private var cameraDenied = false
    @State private var photo: PhotosPickerItem?

    var body: some View {
        ConnectPage(
            title: "Connect this device",
            text: "The first time, scan the setup QR code from your server. After that, open Family on a connected phone and choose Invite caregiver or Link my device. Scan the QR code here."
        ) {
            VStack(spacing: Spacing.controls) {
                if let camera {
                    QRCameraView(camera: camera) { text in
                        self.camera = nil
                        accept(text)
                    } onFailure: {
                        self.camera = nil
                        error = Self.unavailable
                    }
                    .background(Palette.nightSky)
                    .aspectRatio(1, contentMode: .fit)
                    .clipShape(.rect(cornerRadius: Radius.panel))
                    .frame(maxWidth: 340)
                    .accessibilityElement()
                    .accessibilityLabel("QR code camera")
                    Button("Stop camera") { self.camera = nil }.buttonStyle(.secondary)
                } else {
                    Button("Scan QR code", icon: .scanQrCode) { Task { await openCamera() } }.buttonStyle(.primary)
                    let label = IconLabel(photo == nil ? "Choose a QR image" : "Reading…", icon: .image)
                    PhotosPicker(selection: $photo, matching: .images) { label }.buttonStyle(.secondary)
                }
                FormError(error)
                if cameraDenied { SettingsButton() }
                Button("Enter a code instead", action: onManual)
                    .buttonStyle(.text)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("connect-manual")
            }
            .frame(maxWidth: .infinity)
            .disabled(photo != nil)
            PrivacyNote("Images stay on this device.")
            HelpDisclosure(title: "Where’s the setup QR code?") {
                Text("Use a private terminal on the server. For the Docker kit, run `docker exec nurserylog node server/index.ts pair`.")
                Text("From a source checkout, run `docker compose exec app node server/index.ts pair` for Compose or `npm run pair` for a local install.")
            }
            .foregroundStyle(Palette.muted)
        }
        .task(id: photo) {
            guard let photo else { return }
            clearErrors()
            let image = try? await photo.loadTransferable(type: Data.self)
            let text = if let image { await qrCode(in: image) } else { String?.none }
            guard !Task.isCancelled else { return }
            self.photo = nil
            if let text { accept(text) } else { error = "Couldn’t read a QR code. Try a clearer image or enter the code." }
        }
        .onChange(of: scenePhase) { if scenePhase == .background { camera = nil } }
        .onDisappear {
            camera = nil
            clearErrors()
        }
    }

    private static let unavailable = "Camera unavailable. Choose an image or enter the code."

    private func clearErrors() {
        error = ""
        cameraDenied = false
    }

    private func openCamera() async {
        clearErrors()
        guard let device = AVCaptureDevice.default(for: .video) else {
            error = Self.unavailable
            return
        }
        guard await AVCaptureDevice.requestAccess(for: .video) else {
            cameraDenied = true
            error = "Camera access is off. Allow it in Settings, choose an image or enter the code."
            return
        }
        do { camera = try QRCamera(device) } catch { self.error = Self.unavailable }
    }

    private func accept(_ text: String) {
        if let pairing = readPairing(text) {
            onRead(pairing)
        } else {
            error = "Use a NurseryLog QR code from your server or from Family."
        }
    }
}

private nonisolated func qrCode(in image: Data) async -> String? {
    let request = VNDetectBarcodesRequest()
    request.symbologies = [.qr]
    #if targetEnvironment(simulator)
    request.revision = 1 // The simulator can’t run the models that newer ones use.
    #endif
    try? VNImageRequestHandler(data: image).perform([request])
    return request.results?.first?.payloadStringValue
}
