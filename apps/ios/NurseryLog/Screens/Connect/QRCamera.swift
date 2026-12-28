import AVFoundation
import Combine
import SwiftUI

/// A camera session that reports the first QR code it sees.
@MainActor
final class QRCamera: NSObject {
    struct Unavailable: Error {}

    let device: AVCaptureDevice
    nonisolated(unsafe) let session = AVCaptureSession()
    var onRead: ((String) -> Void)?
    // Starting and stopping block, so both happen in order on this queue.
    private let queue = DispatchQueue(label: "camera")

    init(_ device: AVCaptureDevice) throws {
        self.device = device
        super.init()
        let input = try AVCaptureDeviceInput(device: device)
        let output = AVCaptureMetadataOutput()
        guard session.canAddInput(input) else { throw Unavailable() }
        session.addInput(input)
        guard session.canAddOutput(output) else { throw Unavailable() }
        session.addOutput(output)
        // Setting a type the camera doesn't offer raises an exception.
        guard output.availableMetadataObjectTypes.contains(.qr) else { throw Unavailable() }
        output.metadataObjectTypes = [.qr]
        output.setMetadataObjectsDelegate(self, queue: .main)
    }

    func start() { queue.async { self.session.startRunning() } }
    func stop() { queue.async { self.session.stopRunning() } }
}

extension QRCamera: @MainActor AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard let text = objects.lazy.compactMap({ ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }).first, let onRead else { return }
        self.onRead = nil
        onRead(text)
    }
}

/// Shows the camera and runs it only while it is on screen.
struct QRCameraView: View {
    let camera: QRCamera
    let onRead: (String) -> Void
    let onFailure: () -> Void

    var body: some View {
        CameraPreview(camera: camera)
            .onReceive(notifications(AVCaptureSession.runtimeErrorNotification)) { _ in onFailure() }
            .onReceive(notifications(AVCaptureSession.wasInterruptedNotification)) { notification in
                // The scan step closes the camera by itself when the app leaves the screen.
                let reason = (notification.userInfo?[AVCaptureSessionInterruptionReasonKey] as? Int).flatMap(AVCaptureSession.InterruptionReason.init)
                if reason != .videoDeviceNotAvailableInBackground { onFailure() }
            }
            .onAppear {
                camera.onRead = onRead
                camera.start()
            }
            .onDisappear {
                camera.onRead = nil
                camera.stop()
            }
    }

    private func notifications(_ name: Notification.Name) -> some Publisher<Notification, Never> {
        NotificationCenter.default.publisher(for: name, object: camera.session).receive(on: DispatchQueue.main)
    }
}

private struct CameraPreview: UIViewRepresentable {
    let camera: QRCamera

    func makeUIView(context: Context) -> PreviewView { PreviewView(camera) }
    func updateUIView(_ view: PreviewView, context: Context) {}
}

private final class PreviewView: UIView {
    override static var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }

    private var preview: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    // The observation doesn't keep its coordinator alive.
    private var coordinator: AVCaptureDevice.RotationCoordinator?
    private var rotation: NSKeyValueObservation?

    init(_ camera: QRCamera) {
        super.init(frame: .zero)
        preview.session = camera.session
        preview.videoGravity = .resizeAspectFill
        let coordinator = AVCaptureDevice.RotationCoordinator(device: camera.device, previewLayer: preview)
        self.coordinator = coordinator
        // The change can arrive on any thread.
        rotation = coordinator.observe(\.videoRotationAngleForHorizonLevelPreview, options: .initial) { [weak self] coordinator, _ in
            let angle = coordinator.videoRotationAngleForHorizonLevelPreview
            Task { @MainActor in self?.preview.connection?.videoRotationAngle = angle }
        }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }
}
