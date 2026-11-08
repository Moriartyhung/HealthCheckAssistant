// swift-tools-version: 5.10
// HealthCheckCore：iOS Patient／Staff App 共用核心（DTO、HTTP、錯誤、授權、Demo、標籤）。
// Demo 程式與虛構資料全部包在 `#if DEBUG`，Release Build 不會編入。
import PackageDescription

let package = Package(
    name: "HealthCheckCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "HealthCheckCore", targets: ["HealthCheckCore"]),
    ],
    targets: [
        .target(name: "HealthCheckCore"),
        .testTarget(
            name: "HealthCheckCoreTests",
            dependencies: ["HealthCheckCore"],
            resources: [.copy("Fixtures")]
        ),
    ]
)
