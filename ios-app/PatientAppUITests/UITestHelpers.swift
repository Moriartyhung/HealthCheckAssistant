import XCTest

/// 讓 App 連到本機不存在的服務（127.0.0.1:9），網路失敗會立即發生；不代表真實後端驗收。
let unreachableBackendArguments = ["-api_config.base_url", "http://127.0.0.1:9/"]

extension XCUIApplication {
    /// 依文字內容找任何元素（含 accessibility 合併後的元素）。
    func element(containing text: String) -> XCUIElement {
        descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    func byId(_ identifier: String) -> XCUIElement {
        descendants(matching: .any).matching(identifier: identifier).firstMatch
    }

    /// 在 List／Form 中捲動直到元素可點：先往下找，找不到再往上找。
    @discardableResult
    func scrollTo(_ element: XCUIElement, maxSwipes: Int = 8) -> XCUIElement {
        var swipes = 0
        while !(element.exists && element.isHittable) && swipes < maxSwipes {
            swipeUp()
            swipes += 1
        }
        swipes = 0
        while !(element.exists && element.isHittable) && swipes < maxSwipes * 2 {
            swipeDown()
            swipes += 1
        }
        return element
    }

    func attachScreenshot(_ name: String, to testCase: XCTestCase) {
        let attachment = XCTAttachment(screenshot: screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        testCase.add(attachment)
    }
}
