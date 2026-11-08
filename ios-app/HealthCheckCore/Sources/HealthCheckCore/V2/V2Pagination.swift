import Foundation

/// Paging is checked before transport; a multi-page read is not a server snapshot.
enum V2Pagination {
    static func requireRequest(page: Int, size: Int) throws {
        guard (0...2147483647).contains(page), (1...100).contains(size) else { throw V2Error.invalid }
    }

    static func validate<P: V2PageEnvelope>(_ response: P, page: Int, size: Int) throws {
        guard response.total >= 0 else { throw V2Error.server(status: 200) }
        let offset = Int64(page) * Int64(size)
        let expectedCount = max(0, min(Int64(size), response.total - offset))
        guard response.page == page, response.size == size, response.total >= 0,
              Int64(response.items.count) == expectedCount,
              Set(response.items.map(\.id)).count == response.items.count else {
            throw V2Error.server(status: 200)
        }
    }

    static func visits(_ value: V2VisitList, sessionId: String, page: Int, size: Int) throws {
        try validate(value, page: page, size: size)
        guard value.sessionId == sessionId, V2ID.isValid(value.rulesetId), !value.versionCode.isEmpty,
              value.items.allSatisfy({
                  V2ID.isValid($0.visitId) && $0.sessionId == value.sessionId && $0.rulesetId == value.rulesetId
              }) else { throw V2Error.server(status: 200) }
    }

    static func tasks(_ value: V2TaskList, visitId: String, page: Int, size: Int) throws {
        try validate(value, page: page, size: size)
        guard value.visitId == visitId, V2ID.isValid(value.sessionId),
              V2ID.isValid(value.rulesetId), !value.versionCode.isEmpty,
              value.items.allSatisfy({
                  V2ID.isValid($0.taskId) && $0.visitId == value.visitId
                      && $0.sessionId == value.sessionId && $0.rulesetId == value.rulesetId
              }) else { throw V2Error.server(status: 200) }
    }

    /// Rejects observable drift, duplicates, and lack of progress; never returns a partial list.
    static func collect<P: V2PageEnvelope>(
        _ fetch: (Int, Int) async throws -> P
    ) async throws -> [P.Item] {
        var page = 0
        let size = 20
        var items: [P.Item] = []
        var ids = Set<String>()
        var initial: P?
        while true {
            let response = try await fetch(page, size)
            try validate(response, page: page, size: size)
            if let initial {
                guard initial.context == response.context, initial.total == response.total else {
                    throw V2Error.server(status: 200)
                }
            } else {
                initial = response
            }
            for item in response.items {
                guard ids.insert(item.id).inserted else { throw V2Error.server(status: 200) }
                items.append(item)
            }
            guard Int64(items.count) <= response.total else { throw V2Error.server(status: 200) }
            if Int64(items.count) == response.total { return items }
            guard !response.items.isEmpty, page < 2147483647 else { throw V2Error.server(status: 200) }
            page += 1
        }
    }

    /// The caller already has a Visit and Session; no patient identity is inferred from a Task.
    static func requireContext(visit: V2Visit, session: V2Session) throws {
        guard visit.sessionId == session.sessionId, visit.rulesetId == session.rulesetId else {
            throw V2Error.invalid
        }
    }

    static func requireContext(_ page: V2TaskList, visit: V2Visit, session: V2Session) throws {
        guard page.visitId == visit.visitId, page.sessionId == session.sessionId,
              page.rulesetId == session.rulesetId, page.versionCode == session.versionCode else {
            throw V2Error.server(status: 200)
        }
    }

    // Safe on 32- and 64-bit platforms, even for the largest permitted page.
    static func slice<T>(_ items: [T], page: Int, size: Int) throws -> [T] {
        try requireRequest(page: page, size: size)
        let offset = Int64(page) * Int64(size)
        guard offset < Int64(items.count) else { return [] }
        let start = Int(offset)
        return Array(items[start..<min(items.count, start + size)])
    }
}

protocol V2PageEnvelope {
    associatedtype Item: Identifiable where Item.ID == String
    var items: [Item] { get }
    var total: Int64 { get }
    var page: Int { get }
    var size: Int { get }
    var context: [String] { get }
}

extension V2VisitList: V2PageEnvelope {
    var context: [String] { [sessionId, rulesetId, versionCode] }
}

extension V2TaskList: V2PageEnvelope {
    var context: [String] { [visitId, sessionId, rulesetId, versionCode] }
}
