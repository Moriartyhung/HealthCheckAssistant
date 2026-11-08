/// 目前 Build 的設定旗標。
public enum HealthCheckBuild {
    #if DEBUG
    public static let isDebug = true
    #else
    public static let isDebug = false
    #endif

    /// Demo 程式與虛構資料是否編進本 Build。只有 Debug 為 true；Release 不包含任何 Demo 型別或資料。
    public static var demoAvailable: Bool { isDebug }
}
