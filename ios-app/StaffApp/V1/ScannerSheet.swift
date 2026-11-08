import AVFoundation
import SwiftUI
import UIKit
import HealthCheckCore

/// QR 掃描畫面（對應 Android ScannerScreen）。處理：尚未授權、拒絕／受限、沒有相機（例如 Simulator）、
/// 無效 QR、重複回報（ScanDebouncer＋接受後鎖定）。任何情況都可「返回手動輸入」。
struct ScannerSheet: View {
    let target: ScanTarget
    let message: String?
    /// 回傳 true 表示已接受（由 controller 關閉畫面）
    let onScanned: (String) -> Bool
    let onMessage: (String) -> Void
    let onCancel: () -> Void

    @State private var camera: CameraState = .checking
    @State private var debouncer = ScanDebouncer()
    @Environment(\.openURL) private var openURL

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                content
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                if let message {
                    Label(message, systemImage: "exclamationmark.triangle.fill")
                        .font(.subheadline)
                        .foregroundStyle(.white)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(HCTheme.warning, in: RoundedRectangle(cornerRadius: 12))
                        .accessibilityIdentifier("scanMessage")
                }
                Text(target.example)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Button(action: onCancel) {
                    Label("返回手動輸入", systemImage: "keyboard")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                .controlSize(.large)
                .accessibilityIdentifier("backToManualButton")
            }
            .padding()
            .navigationTitle(target.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消", action: onCancel)
                }
            }
            .task { await evaluateCamera() }
        }
    }

    @ViewBuilder
    private var content: some View {
        switch camera {
        case .checking:
            ProgressView("正在確認相機…")
        case .ready:
            QRCameraView(onCode: handle, onFailure: { camera = .failed($0) })
                .clipShape(RoundedRectangle(cornerRadius: 16))
                .overlay {
                    RoundedRectangle(cornerRadius: 16)
                        .strokeBorder(.white.opacity(0.8), style: StrokeStyle(lineWidth: 3, dash: [12, 8]))
                        .padding(40)
                }
                .accessibilityLabel("相機預覽，請將 QR Code 對準框內")
        case .notDetermined:
            CameraMessage(systemImage: "camera", text: "需要相機權限才能掃描 QR Code。") {
                Button("允許相機權限") { Task { await requestAccess() } }
                    .buttonStyle(.borderedProminent)
            }
        case .denied:
            CameraMessage(systemImage: "camera.badge.ellipsis", text: "未取得相機權限，無法掃描 QR Code。\n你仍可返回並手動輸入 ID。") {
                Button("前往系統設定開啟相機權限") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
                .buttonStyle(.borderedProminent)
            }
        case .restricted:
            CameraMessage(systemImage: "lock.fill", text: "此裝置限制使用相機（例如受管理裝置或螢幕使用時間），無法掃描 QR Code。\n請返回手動輸入 ID。") { EmptyView() }
        case .noDevice:
            CameraMessage(systemImage: "video.slash", text: "此裝置沒有可用的相機（例如 Simulator）。\n請返回手動輸入 ID。") { EmptyView() }
        case .failed(let reason):
            CameraMessage(systemImage: "exclamationmark.triangle", text: "\(reason)\n請返回手動輸入 ID。") { EmptyView() }
        }
    }

    /// 相機回報的每個字串：重複值先由 debouncer 過濾；controller 接受後鎖定，不再送出任何處理。
    private func handle(_ raw: String) {
        guard debouncer.shouldHandle(raw) else { return }
        if onScanned(raw) {
            debouncer.lock()
        }
    }

    private func evaluateCamera() async {
        guard AVCaptureDevice.default(for: .video) != nil else {
            camera = .noDevice
            return
        }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            camera = .ready
        case .notDetermined:
            camera = .notDetermined
            await requestAccess()
        case .denied:
            camera = .denied
        case .restricted:
            camera = .restricted
        @unknown default:
            camera = .denied
        }
    }

    private func requestAccess() async {
        let granted = await AVCaptureDevice.requestAccess(for: .video)
        camera = granted ? .ready : .denied
    }
}

enum CameraState: Equatable {
    case checking
    case ready
    case notDetermined
    case denied
    case restricted
    case noDevice
    case failed(String)
}

private struct CameraMessage<Actions: View>: View {
    let systemImage: String
    let text: String
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: systemImage)
                .font(.system(size: 48))
                .foregroundStyle(.secondary)
            Text(text)
                .multilineTextAlignment(.center)
                .accessibilityIdentifier("cameraStateMessage")
            actions()
        }
        .padding()
    }
}

/// AVFoundation QR 掃描預覽。只負責讀出字串，不做任何健檢資格判斷。
struct QRCameraView: UIViewRepresentable {
    let onCode: (String) -> Void
    let onFailure: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onCode: onCode, onFailure: onFailure)
    }

    func makeUIView(context: Context) -> PreviewView {
        let view = PreviewView()
        view.previewLayer.videoGravity = .resizeAspectFill
        context.coordinator.configure(view)
        return view
    }

    func updateUIView(_ uiView: PreviewView, context: Context) {
        context.coordinator.onCode = onCode
    }

    static func dismantleUIView(_ uiView: PreviewView, coordinator: Coordinator) {
        coordinator.stop()
    }

    final class PreviewView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var previewLayer: AVCaptureVideoPreviewLayer {
            // layerClass 固定為 AVCaptureVideoPreviewLayer
            layer as! AVCaptureVideoPreviewLayer
        }
    }

    @MainActor
    final class Coordinator: NSObject, AVCaptureMetadataOutputObjectsDelegate {
        var onCode: (String) -> Void
        let onFailure: (String) -> Void
        private let session = AVCaptureSession()
        private let sessionQueue = DispatchQueue(label: "healthcheck.staff.camera")

        init(onCode: @escaping (String) -> Void, onFailure: @escaping (String) -> Void) {
            self.onCode = onCode
            self.onFailure = onFailure
        }

        func configure(_ view: PreviewView) {
            guard let device = AVCaptureDevice.default(for: .video),
                  let input = try? AVCaptureDeviceInput(device: device),
                  session.canAddInput(input) else {
                onFailure("無法啟動相機")
                return
            }
            session.beginConfiguration()
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else {
                session.commitConfiguration()
                onFailure("無法讀取相機影像")
                return
            }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            guard output.availableMetadataObjectTypes.contains(.qr) else {
                session.commitConfiguration()
                onFailure("此相機不支援 QR Code 辨識")
                return
            }
            output.metadataObjectTypes = [.qr]
            session.commitConfiguration()
            view.previewLayer.session = session
            let session = self.session
            sessionQueue.async { session.startRunning() }
        }

        func stop() {
            let session = self.session
            sessionQueue.async {
                if session.isRunning { session.stopRunning() }
            }
        }

        nonisolated func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
            let values = metadataObjects
                .compactMap { ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }
                .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            guard let value = values.first else { return }
            // delegate queue 設為 main，因此可以安全切回主執行緒狀態。
            MainActor.assumeIsolated {
                onCode(value)
            }
        }
    }
}
