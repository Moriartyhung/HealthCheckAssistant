import XCTest

/// Staff App 在 Simulator 上的實際操作測試。
/// V1：手動輸入、驗證、相機不可用時的退路；後端刻意指向不存在的位址，只驗證錯誤處理（不是真實後端驗收）。
/// V2 Demo：只操作 App 記憶體中的合成資料。
final class StaffAppUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    private func launch(_ arguments: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = unreachableBackendArguments + arguments
        app.launch()
        return app
    }

    // MARK: V1

    func testV1ManualInputValidationAndBackendUnavailable() {
        let app = launch()
        let check = app.buttons["checkEligibilityButton"]
        XCTAssertTrue(check.waitForExistence(timeout: 15))

        check.tap()
        XCTAssertTrue(app.element(containing: "請輸入或掃描 Patient ID").waitForExistence(timeout: 5))
        XCTAssertTrue(app.element(containing: "請輸入或掃描 Station ID").exists)

        let patient = app.textFields["patientIdField"]
        patient.tap()
        patient.typeText("P001")
        let station = app.textFields["stationIdField"]
        station.tap()
        station.typeText("S002")
        app.attachScreenshot("staff-v1-manual-input", to: self)

        check.tap()
        XCTAssertTrue(app.element(containing: "無法完成資格檢查").waitForExistence(timeout: 25))
        XCTAssertTrue(app.element(containing: "無法連線到伺服器").exists)
        XCTAssertFalse(app.buttons["confirmCompleteButton"].exists, "WS1 失敗時不可出現完成按鈕")
        XCTAssertEqual(patient.value as? String, "P001")
        app.attachScreenshot("staff-v1-backend-unavailable", to: self)
    }

    func testV1ScannerWithoutCameraFallsBackToManualInput() {
        let app = launch()
        let scan = app.buttons["scanPatientButton"]
        XCTAssertTrue(scan.waitForExistence(timeout: 15))
        scan.tap()
        XCTAssertTrue(app.byId("cameraStateMessage").waitForExistence(timeout: 10), "Simulator 應顯示相機狀態（沒有相機或未授權）")
        app.attachScreenshot("staff-v1-scanner-no-camera", to: self)
        app.buttons["backToManualButton"].tap()
        XCTAssertTrue(app.buttons["checkEligibilityButton"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.textFields["patientIdField"].exists)
    }

    // MARK: V2 Demo

    private func openDemo(_ scenario: String? = nil) -> XCUIApplication {
        var args = ["-HCLaunchRoute", "demo"]
        if let scenario { args += ["-HCDemoScenario", scenario] }
        let app = launch(args)
        XCTAssertTrue(app.byId("demoBanner").waitForExistence(timeout: 15))
        return app
    }

    private func choose(_ app: XCUIApplication, picker: String, option: String) {
        let button = app.scrollTo(app.buttons[picker])
        XCTAssertTrue(button.waitForExistence(timeout: 10), "找不到 \(picker)")
        button.tap()
        let item = app.buttons[option]
        XCTAssertTrue(item.waitForExistence(timeout: 5), "找不到選項 \(option)")
        item.tap()
    }

    private func tap(_ app: XCUIApplication, _ identifier: String) {
        let button = app.buttons[identifier]
        // List 只載入畫面內的列：先捲動找到，再確認存在。
        app.scrollTo(button)
        XCTAssertTrue(button.waitForExistence(timeout: 10), "找不到按鈕 \(identifier)")
        button.tap()
    }

    private func waitMessage(_ app: XCUIApplication, _ text: String) {
        XCTAssertTrue(app.element(containing: text).waitForExistence(timeout: 10), "沒有出現訊息：\(text)")
    }

    func testV2DemoCheckInQueueStartComplete() {
        let app = openDemo()
        XCTAssertTrue(app.element(containing: "DRAFT（準備中）").waitForExistence(timeout: 10), "預設場次為 DRAFT，操作停用")
        choose(app, picker: "sessionPicker", option: "DEMO-OPEN（OPEN）")

        tap(app, "checkIn-DEMO-T6")
        waitMessage(app, "示範甲 已報到（模擬）")
        tap(app, "queue-DEMO-T6")
        waitMessage(app, "已排入本站（模擬）")
        tap(app, "start-DEMO-T6")
        waitMessage(app, "開始檢查（模擬）")
        tap(app, "complete-DEMO-T6")
        let confirm = app.alerts.buttons["確認完成"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        confirm.tap()
        waitMessage(app, "報到服務（示範） 已完成（模擬）")
        XCTAssertEqual(app.byId("status-DEMO-T6").label, "已完成")
        app.attachScreenshot("staff-v2-demo-completed", to: self)
    }

    func testV2DemoAbortRequiresReason() {
        let app = openDemo()
        choose(app, picker: "sessionPicker", option: "DEMO-OPEN（OPEN）")
        choose(app, picker: "checkpointPicker", option: "影像站（示範）")

        let field = app.scrollTo(app.textFields["abortReasonField"])
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 30))

        tap(app, "abort-DEMO-T4")
        let confirm = app.alerts.buttons["確認中止"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        confirm.tap()
        waitMessage(app, "請填寫中止原因。")
        XCTAssertEqual(app.byId("status-DEMO-T4").label, "檢查中", "被拒絕的中止不改資料")
        app.attachScreenshot("staff-v2-demo-abort-reason-required", to: self)

        let reasonField = app.scrollTo(app.textFields["abortReasonField"])
        reasonField.tap()
        reasonField.typeText("受檢者不適")
        tap(app, "abort-DEMO-T4")
        XCTAssertTrue(app.alerts.buttons["確認中止"].waitForExistence(timeout: 5))
        app.alerts.buttons["確認中止"].tap()
        waitMessage(app, "已中止（模擬），項目回到待檢查")
        XCTAssertEqual(app.byId("status-DEMO-T4").label, "待檢查")
    }

    func testV2DemoForbiddenAndConflictScenarios() {
        for (scenario, text) in [("forbidden", "沒有執行此操作的權限"), ("conflict", "已被其他人更新")] {
            let app = openDemo(scenario)
            choose(app, picker: "sessionPicker", option: "DEMO-OPEN（OPEN）")
            tap(app, "checkIn-DEMO-T6")
            waitMessage(app, text)
            XCTAssertTrue(app.scrollTo(app.buttons["checkIn-DEMO-T6"]).exists, "\(scenario)：被拒絕後仍是未報到")
            app.attachScreenshot("staff-v2-demo-\(scenario)", to: self)
            app.terminate()
        }
    }

    func testV2DemoOfficialScenarioIsNotEnabled() {
        let app = openDemo("official")
        waitMessage(app, "正式 API 未啟用")
        XCTAssertFalse(app.buttons["checkIn-DEMO-T6"].exists, "正式 API 情境不可顯示 Demo 資料")
        app.attachScreenshot("staff-v2-demo-official", to: self)
    }
}
