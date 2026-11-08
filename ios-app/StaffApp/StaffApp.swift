import SwiftUI
import HealthCheckCore

@main
struct StaffApp: App {
    @State private var settings: HCServerSettings
    @State private var controller: StaffV1Controller

    init() {
        let settings = HCServerSettings()
        _settings = State(initialValue: settings)
        _controller = State(initialValue: StaffV1Controller(service: RemoteStaffV1Service(baseURL: settings.url)))
    }

    var body: some Scene {
        WindowGroup {
            StaffRootView(controller: controller)
                .environment(settings)
                .tint(HCTheme.primary)
                .onChange(of: settings.baseURL) {
                    // Base URL 變更：更換服務並清除舊結果（避免把舊伺服器的 code1 送到新伺服器）。
                    controller.replaceService(RemoteStaffV1Service(baseURL: settings.url))
                }
        }
    }
}

/// 導覽目的地。
enum StaffRoute: Hashable {
    /// V2 站點 Demo（只在 Debug Build 可進入）
    case demo
}

struct StaffRootView: View {
    @Environment(HCServerSettings.self) private var settings
    let controller: StaffV1Controller
    @State private var path: [StaffRoute] = []

    var body: some View {
        NavigationStack(path: $path) {
            StaffHomeView(controller: controller, demoAvailable: HealthCheckBuild.demoAvailable)
                .navigationDestination(for: StaffRoute.self) { route in
                    switch route {
                    case .demo:
                        demoDestination
                    }
                }
        }
        .task { applyLaunchRoute() }
    }

    @ViewBuilder
    private var demoDestination: some View {
        #if DEBUG
        StaffDemoView(baseURL: settings.url)
        #else
        ContentUnavailableView("尚未開放", systemImage: "lock", description: Text("此版本不包含 V2 Demo。"))
        #endif
    }

    /// Debug 限定：`-HCLaunchRoute demo` 直接開啟 V2 Demo（供 scripts/verify.sh 截圖）。Release 不讀取。
    private func applyLaunchRoute() {
        #if DEBUG
        if path.isEmpty, UserDefaults.standard.string(forKey: "HCLaunchRoute") == "demo" {
            path = [.demo]
        }
        #endif
    }
}
