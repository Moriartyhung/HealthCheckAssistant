import SwiftUI
import HealthCheckCore

@main
struct PatientApp: App {
    @State private var settings = ServerSettings()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(settings)
                .tint(HCTheme.primary)
        }
    }
}

/// 導覽目的地。
enum PatientRoute: Hashable {
    /// V1 正式查詢結果
    case progress(patientId: String)
    /// V2 Demo（只在 Debug Build 可進入）
    case demo
}

struct RootView: View {
    @Environment(ServerSettings.self) private var settings
    @State private var path: [PatientRoute] = []

    var body: some View {
        NavigationStack(path: $path) {
            PatientHomeView(
                onQuery: { path.append(.progress(patientId: $0)) },
                onOpenDemo: demoEntry
            )
            .navigationDestination(for: PatientRoute.self) { route in
                switch route {
                case .progress(let patientId):
                    PatientProgressView(patientId: patientId, baseURL: settings.url)
                case .demo:
                    demoDestination
                }
            }
        }
        .task { applyLaunchRoute() }
    }

    /// Release Build 沒有 Demo 入口（回傳 nil，首頁不顯示按鈕）。
    private var demoEntry: (() -> Void)? {
        #if DEBUG
        return { path.append(.demo) }
        #else
        return nil
        #endif
    }

    @ViewBuilder
    private var demoDestination: some View {
        #if DEBUG
        PatientDemoView(baseURL: settings.url)
        #else
        ContentUnavailableView("尚未開放", systemImage: "lock", description: Text("此版本不包含 V2 Demo。"))
        #endif
    }

    /// Debug 限定：以啟動參數直接開啟指定畫面，供 scripts/verify.sh 在 Simulator 截圖驗證導覽。
    /// 例：`-HCLaunchRoute demo`、`-HCLaunchRoute progress:P001`。Release 不讀取此參數。
    private func applyLaunchRoute() {
        #if DEBUG
        guard path.isEmpty, let raw = UserDefaults.standard.string(forKey: "HCLaunchRoute") else { return }
        if raw == "demo" {
            path = [.demo]
        } else if raw.hasPrefix("progress:") {
            let id = String(raw.dropFirst("progress:".count))
            if PatientIDValidator.validate(id) == nil { path = [.progress(patientId: id)] }
        }
        #endif
    }
}
