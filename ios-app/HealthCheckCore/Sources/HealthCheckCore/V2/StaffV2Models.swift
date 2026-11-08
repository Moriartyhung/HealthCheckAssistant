import Foundation

// 工作人員 App 用到的 V2 站點資料。
// - V2*Response：對齊後端 main 已實作的 DTO（definition/dto/CheckpointResponse、OfferingResponse、LocationResponse）。
// - V2Checkpoint／V2Offering：畫面用的精簡版本（與 Android V2Checkpoint／V2Offering 相同欄位）。

/// LocationResponse
public struct V2LocationResponse: Codable, Equatable, Sendable {
    public var rulesetId: String?
    public var locationId: String
    public var locationCode: String?
    public var locationName: String?
    public var buildingName: String?
    public var floorLabel: String?
}

/// CheckpointResponse（GET /api/v2/rulesets/{versionCode}/checkpoints）
public struct V2CheckpointResponse: Codable, Equatable, Sendable {
    public var rulesetId: String
    public var checkpointId: String
    public var checkpointCode: String
    public var checkpointName: String
    public var locationId: String?
    public var legacyStationId: String?
    public var sourceLine: Int64?
    public var sourceRef: String?
    public var location: V2LocationResponse?
}

/// OfferingResponse（GET /api/v2/rulesets/{versionCode}/offerings）
public struct V2OfferingResponse: Codable, Equatable, Sendable {
    public var rulesetId: String
    public var offeringId: String
    public var examDefId: String
    public var checkpointId: String
    public var examCode: String
    public var checkpointCode: String
    public var sourceMinutes: Int64?
    public var durationSec: Int64?
    public var resourceDemand: Int64?
    public var sourceLine: Int64?
    public var sourceRef: String?
}

/// 健檢站點（畫面用）。locationName 取自同版 location。
public struct V2Checkpoint: Equatable, Sendable, Identifiable, Hashable {
    public var checkpointId: String
    public var checkpointCode: String
    public var checkpointName: String
    public var locationName: String?

    public var id: String { checkpointId }

    public init(checkpointId: String, checkpointCode: String, checkpointName: String, locationName: String?) {
        self.checkpointId = checkpointId
        self.checkpointCode = checkpointCode
        self.checkpointName = checkpointName
        self.locationName = locationName
    }

    init(_ response: V2CheckpointResponse) {
        self.init(
            checkpointId: response.checkpointId,
            checkpointCode: response.checkpointCode,
            checkpointName: response.checkpointName,
            locationName: response.location?.locationName
        )
    }
}

/// 某檢查項目可在哪個站點做（畫面用）。
public struct V2Offering: Equatable, Sendable, Identifiable {
    public var offeringId: String
    public var examDefId: String
    public var checkpointId: String
    public var examCode: String
    public var checkpointCode: String

    public var id: String { offeringId }

    public init(offeringId: String, examDefId: String, checkpointId: String, examCode: String, checkpointCode: String) {
        self.offeringId = offeringId
        self.examDefId = examDefId
        self.checkpointId = checkpointId
        self.examCode = examCode
        self.checkpointCode = checkpointCode
    }

    init(_ response: V2OfferingResponse) {
        self.init(
            offeringId: response.offeringId,
            examDefId: response.examDefId,
            checkpointId: response.checkpointId,
            examCode: response.examCode,
            checkpointCode: response.checkpointCode
        )
    }
}
