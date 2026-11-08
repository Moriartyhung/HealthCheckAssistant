import XCTest

/// Patient App 回歸測試（Simulator 實際操作）。後端刻意指向不存在的位址，只驗證錯誤處理，不是真實後端驗收。
final class PatientAppUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    func testQueryErrorThenOpenDemo() {
        let app = XCUIApplication()
        app.launchArguments = unreachableBackendArguments
        app.launch()

        let field = app.textFields["patientIdField"]
        XCTAssertTrue(field.waitForExistence(timeout: 15))
        field.tap()
        field.typeText("P001")
        app.buttons["queryButton"].tap()
        XCTAssertTrue(app.element(containing: "查詢失敗").waitForExistence(timeout: 25))
        XCTAssertTrue(app.element(containing: "無法連線到伺服器").exists)
        app.attachScreenshot("patient-v1-query-error", to: self)

        app.navigationBars.buttons.element(boundBy: 0).tap()
        let demo = app.buttons["openDemoButton"]
        XCTAssertTrue(demo.waitForExistence(timeout: 5))
        demo.tap()
        XCTAssertTrue(app.byId("demoBanner").waitForExistence(timeout: 10))
        XCTAssertTrue(app.element(containing: "示範甲").waitForExistence(timeout: 10))
        XCTAssertTrue(app.scrollTo(app.element(containing: "健檢場次：DEMO-OPEN")).exists)
        app.attachScreenshot("patient-v2-demo", to: self)
    }
}
