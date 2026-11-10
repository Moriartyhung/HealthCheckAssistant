# 統一排程契約提案 v0.2

日期：2026-11-10。**PROPOSAL／未經雙方或老師核定**。不是既有Java draft1或Python0.1可以直接讀取的契約。本文件沒有實作adapter、solver、HTTP、認證、結果驗證器或發布。

## 1. 選擇及責任

建議新共同schema＋Java/Python adapter。保留原Java及Python格式；不用任一現有格式強行覆蓋另一方。直接用Python0.1會失版本、occurrence與時間精度；直接用Java draft1仍缺目標、完整lock與求解準備。
E：來源欄位見27表格。N：本文件所有新增envelope、effective windows、task-bound constraints、selection、capabilities、resultStatus／acceptance gate均是提案。J：版本名／hash profile／solver limits／candidate ownership須雙方確認。T：需求／variant／首末／臨床／optional／travel／目標政策須老師及流程負責人核定。以下合成值不是任何正式預設。

Java負責可信PATIENT映射與最小alias、身份scope、核定／撤銷、不可變snapshot、所有版本／hash、候選授權集合、live重驗與未來發布授權。Python只解已準備資料，沒有Oracle憑證，不生成正式Task ID，不核定來源，不發布。
Run及candidate ID由Java為本次run配發；本輪沒有DB allocator，合成fixture自行指定隔離ID。result不含Python配發的planTaskId，未來持久化ID另由Java產生。

## 2. Wire型別與必要性

- Envelope必填：contractVersion/correlationId/snapshotId/inputHash/payload；result必須echo同四個metadata。未知版本拒絕UNSUPPORTED_CONTRACT，不自動降級。
- 所有entity ID、revision、rowVersion、stateRev、generation、occurrenceNo、orderNo及windowNo是十進位字串；來源NUMBER19或NUMBER10上限沿現有Java。ID正數、版本非負；不接受前導零／浮點／布林。correlation／snapshot／subject alias是有界opaque字串。
- duration／時間偏移／capacity／resourceDemand是JSON整數，明確排除boolean；proposal wire限安全整數範圍0..9007199254740991，再依CP-SAT模型及相乘加總做更嚴格溢位檢查，不能靠wire界線保證模型安全。
- required必填boolean；variantCode必填並由核定policy查核，UNKNOWN不是GENERAL。required=true必SELECTED，不能EXCLUDED。required=false必帶SELECTED／EXCLUDED／UNDECIDED；SELECTED必有Java核實的selectionEvidenceRef，否則DATA_INCOMPLETE。UNDECIDED不給candidate、不自動排入，結果列omissions；若臨床policy要求先決定才能排程，Java整批阻擋。optional自動擇優不在本版範圍。
- 每個實際occurrence獨立taskId，唯一(visitId,examDefId,occurrenceNo)。相同exam不同occurrence合法；不能從patient+exam生成ID。visit occurrence與task occurrence不同。
- 全部頂層collection必須存在。未知null是DATA_INCOMPLETE，明確[]表示已確認空；語意依種類判斷（無candidate的必做task阻擋）。已知不適用的scalar允許顯式null，不能補成0、false或空字串。未知JSON欄位、duplicate key、非有限數字、非法Unicode及超限payload拒絕；具體大小／列數／solver資源上限由雙方配置，未協調前不開服務。
- source(reference,revision,contentHash,generation,approvalStatus)為最小投影；demandSource另必填catalogHash、policyRef、policyHash（String），保留Java既有Catalog與需求政策追溯，不取代Java完整registry證據。正式proposal需每項policy/catalog/mapping等完整hash及有效核定版本，缺則阻擋；範例SYNTHETIC_TEST_ONLY不可升格APPROVED。上傳approved旗標不授權。

## 3. 時間與無損轉換

採SECOND、tickSec=1與共同epochAt（ISO-8601含offset，保留至6位微秒）。epochAt=Session.startsAt，另存timezoneRegion（IANA region）。Instant以offset解讀，region用於驗當日offset與當地業務規則；若矛盾拒絕。禁止以不含offset的local time直接代表instant。
每個絕對時間t都必須滿足 t.toInstant - epochAt.toInstant = 整數秒；持續時間／travel也須精確整秒。共同微秒epoch是合法的，例如epoch .123456到t .123456+105秒；微秒餘數不同且差不是整秒則TIME_PRECISION_UNSUPPORTED／INPUT_INVALID。不得round、floor、ceil。
start/end/horizon與effective windows使用相對非負整數秒，半開區間[start,end)。新增任務必0<=start<end<=horizon。觀察若必須早於epoch且本版不能表達，拒絕INITIAL_OBSERVATION_UNSUPPORTED，不截成0；未來另議signed offsets或absolute observation schema。
還原結果為epoch.toInstant.plusSeconds(offset)，顯示用同一timezoneRegion及實際當刻offset；不可固定沿用跨DST前的offset。序列化成含offset時間時須保持相同Instant與原精度。
舊Python minute adapter只可在所有相對時間、duration、travel、constraint邊界均可整除60且日期／offset語意等價時使用；否則UNSUPPORTED_TIME_PRECISION，不用105秒→2分鐘。建議直接改新model為秒，不長期依賴受限adapter。
跨午夜靠Instant差，不做HH:mm相減。DST重複當地時間須明確offset，缺offset拒絕；不存在當地時間拒絕。localTime軟偏好必由Java依明確日期／region政策解析成targetSec，歧義不猜。

## 4. 資源、約束與候選

Station(checkpoint)只定位置；Offering連exam與station，durationSec/resourceDemand屬Offering。Java提供可信capacityWindows及展開後effectiveOfferWindows（CP日曆∩ALLOW−BLOCK）；Python核對candidate完整包含於有效窗、duration與capacity。原始來源window refs與hash在snapshot保存。capacity變動時逐段累加，不把task跨段整段套單一容量。共享跨站資源尚未定義；若來源需要，回UNSUPPORTED_CAPABILITY，不當作不存在。
Java配發candidateId，包含run/task/visit/session/ruleset/exam/offering/checkpoint/location/window、earliest/latestEnd/duration/resourceDemand。位置由選中的Offering決定，不存在每task唯一位置假設。窗口可多個，各自candidate；必做／選定task恰選一。Python不可增加candidate。
travelEdges只放已核定EDGE selectedSec與min/max、mobility／source；有向，不能推對稱／中點／同地點預設。Java按已核定coverage policy確認必要路徑；Python也檢查實際選擇所需路徑。對可能選擇缺邊不能用0繼續。HINT留Java來源庫，不進EDGE清單。
constraints是Java依核定規則與occurrence配對解析的task-bound限制。PRECEDENCE含from/toTask、START/END anchor、min/max lag；硬約束不設penalty。FIRST／LAST必由已核定需求及policy產生明確precedence，不能補新task。沒支援的HARD種類必UNSUPPORTED_CAPABILITY，不可warning後略過。
softPreferences不阻擋可行性；END_BY示例以targetSec與taskIds表示。其他類型需新capability與明確定義；空腹臨床HARD與建議PRIORITY不得混合。
objective明確policyRef、direction、aggregation、components、weight（整數字串）、unit。proposal最小子集WEIGHTED_SUM/MINIMIZE，缺核定或未知component阻擋。LEXICOGRAPHIC只可版本協商後新增，不能以任意大權重替代。queueWaitSec不含travel；elapsedNonServiceSec含travel，名稱及計算必分開。全部目標加總先檢查CP-SAT整數溢位。

## 5. Snapshot／Hash與可信性

J提案：inputHash = 小寫SHA-256(RFC8785 canonical UTF-8(payload))，不含envelope避免自參照；contractVersion由雙方schema獨立比對，correlation/snapshot/run也各自比對。payload含run與policy/來源/版本/全部求解事實。baseRevisionHash同算法只hash payload.revisionVector；它不是完整inputHash，也不能取代逐列rowVersion與來源證據。
數值僅安全整數，非整數目標值用十進位字串；禁止NaN/Infinity與duplicate keys。陣列順序有意義，不能任意排序；每次Java保存實際canonical bytes及完整snapshot，Python照同範圍驗hash。Unicode不做隱含normalize；escape／key排序以RFC8785為準，不以json.dumps的一般行為宣稱全Unicode兼容。跨語言canonical實作與Unicode golden vectors尚未建立，為進fixture的工程待確認項。
下方範例只有ASCII字串／安全整數，hash由compact sorted-key UTF-8產生，符合此受限範例的canonical表示；不是完整RFC8785實作驗證。source hash是合成label的SHA-256，不是正式文件hash或核定證據。
Java非wire evidence仍只在可信呼叫端。Python回傳相同hash只證明echo／內容對應，不證明scope、source、policy已核定。接收及未來發布前Java重查全部rowVersions、active cal、demand／scope／owner／policy／locks／observations generation；不同拒絕STALE_SNAPSHOT，撤權／撤銷亦拒絕，不回退舊cache。

## 6. 執行狀態、鎖與初始版能力

本proposal可先實作INITIAL_PENDING_ONLY：只有PENDING、完整初始觀察與明確空locks才可走此profile。Task.status未知、IN_PROGRESS／COMPLETED、人工鎖或受取消影響的重排，缺完整shape即DATA_INCOMPLETE或UNSUPPORTED_CAPABILITY，不靜默剔除或重排。
後續execution profile提案：actualInterval(taskId,offeringId,startSec,endSec,observationRevision,source)、manualLock(taskId,candidateId,startSec,endSec,lockRevision,source)、inProgress(startSec,offeringId,observedAt,remainingDurationEvidence)。這些欄位尚未定完整wire schema；剩餘duration及可調整性須老師核定，未定不允許在本版輸入任意object。locks非空在INITIAL_PENDING_ONLY直接拒絕。CANCELLED不產生新assignment，但如何影響既有plan及後續task須另議，不能當全部正常PENDING。

## 7. 狀態分層與接受gate

resultStatus是處理結果，solver.solveStatus是原始CP-SAT狀態（未執行為NOT_RUN）；acceptanceStatus為Java獨立驗收狀態，publishStatus本版只能NOT_PUBLISHED。Python不能宣稱Java已接受。

| resultStatus | solver.solveStatus | assignments | 接受結果 |
|---|---|---|---|
| OPTIMAL | OPTIMAL | Pythoncheck通過才可附 | 待Java驗收；在該模型／目標下證明最優，不等於政策核定 |
| FEASIBLE | FEASIBLE | 同上 | 有可行解、未證明最優，不能顯示最佳化完成 |
| INFEASIBLE | INFEASIBLE | [] | 無解；不改舊plan |
| UNKNOWN | UNKNOWN | [] | 未知；terminationReason可UNSPECIFIED，不能一律TIME_LIMIT |
| MODEL_INVALID | MODEL_INVALID | [] | 模型無效；不能改報資料無解 |
| DATA_INCOMPLETE | NOT_RUN | [] | 缺件，issues列code/path，不呼叫solver |
| INPUT_INVALID | NOT_RUN | [] | JSON/domain/parent錯誤；Java舊INVALID_INPUT映射此值 |
| SOLVER_UNAVAILABLE | NOT_RUN | [] | 套件／服務不可用；保留安全code，不傳stderr |
| CHECK_FAILED | 保留原始OPTIMAL/FEASIBLE供診斷 | [] | REJECTED；failure=RESULT_REJECTED，不得回可接受排程 |

UNSUPPORTED_CONTRACT／UNSUPPORTED_CAPABILITY／STALE_SNAPSHOT／SOLVER_FAILED是failure.code；resultStatus用INPUT_INVALID或CHECK_FAILED按發生層映射。服務deadline未拿到結果是運輸失敗，不偽造solver UNKNOWN；真正solver回UNKNOWN且有deadline證據才terminationReason=TIME_LIMIT。未知solver status拒絕協議，不悄悄映射成UNKNOWN。
Pythoncheck失敗時候選assignment僅可在受控診斷內保存，不放公共assignments；raw solveStatus可保留但resultStatus必CHECK_FAILED、acceptanceStatus=REJECTED。Javacheck失敗時也在Java建立CHECK_FAILED／REJECTED，不改寫原始solver診斷證據。沒有解的正常結果不需要偽造checker PASSED。
Java驗收順序：strict schema／capability → envelope/run/snapshot/hash/revision → parents與所有Task/candidate ID／exactly once及omissions → time/Offering/windows/resource/travel → HARD/locks/observations → SOFT與objective重算 → live freshness／授權。Pythonchecker只算附帶證據，不是授權。OPTIMAL證明本身不由Java重跑solver證明；Java驗可行性與目標數值，不冒稱獨立證明optimality。
objectiveValue/bestBound/relativeGap用nullable十進位字串。提案gap=abs(objectiveValue-bestBound)/max(1,abs(objectiveValue))，MINIMIZE須bound<=objective；缺任一值回null。四捨五入只限gap顯示（提議12位HALF_EVEN），不能影響時間／狀態，老師另決定可接受gap。未知或非最優不填假0。
issues為有界code/path/severity/blocking，不攜真病人值或原始exception。CHECK_FAILED不允許WARNING掩蓋blocking。

## 8. 完整可解析的統一輸入 JSON

這是合成、未執行、未核定的新格式。三個相同exam的獨立occurrence；第三個optional未決不給candidate。兩處Offering、105秒duration、有向45/75秒travel、HARD順序及SOFT偏好均為測試值。此fixture不聲稱滿足老師的首末政策，使用隔離合成policy，不用來正式排程。

```json
{
  "contractVersion": "hc-scheduler/0.2-proposal",
  "correlationId": "SYN-REQUEST-1",
  "snapshotId": "SYN-SNAPSHOT-1",
  "inputHash": "38c5b454c3d6edfd8271edc93e89e428a017108fff6096371dca5bf60ceac4ae",
  "payload": {
    "dataClass": "SYNTHETIC",
    "scenarioId": "SYN-CROSS-LANGUAGE-001",
    "capturedAt": "2099-01-01T15:59:00Z",
    "time": {
      "unit": "SECOND",
      "tickSec": 1,
      "epochAt": "2099-01-02T00:00:00.123456+08:00",
      "horizonSec": 3600,
      "timezoneRegion": "Asia/Taipei"
    },
    "session": {
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "mode": "LIVE",
      "status": "OPEN",
      "startsAt": "2099-01-02T00:00:00.123456+08:00",
      "endsAt": "2099-01-02T01:00:00.123456+08:00",
      "rowVersion": "1",
      "stateRev": "7",
      "activeCalRev": "1"
    },
    "ruleset": {
      "rulesetId": "2",
      "versionCode": "SYN-R1",
      "status": "APPROVED",
      "rowVersion": "1",
      "source": {
        "reference": "SYN-RULESET",
        "revision": "1",
        "contentHash": "d4c6a9565dd47259e2ed9f48e643077939bbf337dc1e6c15742bac75b22e834a",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      }
    },
    "calendar": {
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "calRev": "1",
      "rowVersion": "1",
      "status": "PUBLISHED",
      "source": {
        "reference": "SYN-CALENDAR",
        "revision": "1",
        "contentHash": "eb323c5587564cad4877eca7e17a46961c0f2556e536e55d5690aa700e2750bb",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      }
    },
    "revisionVector": {
      "sessionRowVersion": "1",
      "stateRev": "7",
      "rulesetRowVersion": "1",
      "calendarRev": "1",
      "calendarRowVersion": "1",
      "scopeGeneration": "1",
      "writerGeneration": "1",
      "observationRevision": "1",
      "lockRevision": "1",
      "policyRevision": "1"
    },
    "policies": {
      "scheduling": {
        "reference": "SYN-SCHEDULING",
        "revision": "1",
        "contentHash": "18b52cdc470566c2257b11a3eb588f1de00c60facbc8eb643f03eed5e308ea1f",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "objective": {
        "reference": "SYN-OBJECTIVE",
        "revision": "1",
        "contentHash": "e12e48d1925cac05bfc125fcb493f8e02f7930d5ab4ec051e4de189189dcfb18",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "travel": {
        "reference": "SYN-TRAVEL",
        "revision": "1",
        "contentHash": "44ef13cd1d8c71810e7bebfb9e4e2ce0911e0284c96b587be2832674f48c49e2",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "alias": {
        "reference": "SYN-ALIAS",
        "revision": "1",
        "contentHash": "050b2746bbd21c46d73f24ef95358dffc1f938a137eef22db6d73d91ca2de901",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "selection": {
        "reference": "SYN-SELECTION",
        "revision": "1",
        "contentHash": "db76e93ff3e2adfbfa1cd3542e26bfab38045187ca3a1667debffeb8266d0700",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      }
    },
    "visits": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "visitId": "3",
        "subjectRef": "SYN-SUBJECT-1",
        "occurrenceNo": "1",
        "status": "PLANNED",
        "flowMode": "ADVANCED",
        "mobilityProfile": "WALK",
        "rowVersion": "1",
        "releaseSec": 0,
        "dueSec": 3600,
        "initialObservation": {
          "locationId": "10",
          "atSec": 0,
          "source": {
            "reference": "SYN-OBSERVATION",
            "revision": "1",
            "contentHash": "befcfd62cc3bd548725bee0a113cfef10e964182ddd30e04ce9898cac7017b1b",
            "generation": "1",
            "approvalStatus": "SYNTHETIC_TEST_ONLY"
          }
        },
        "demandSource": {
          "reference": "SYN-DEMAND",
          "revision": "1",
          "contentHash": "25702f2d502c238f2372342c1a41ac2693ebd8eabe69a8dba1810b4f8f17f675",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY",
          "catalogHash": "b9a7fd4642f613bf495646b06c1af4e43479c2de128c22e1f4ca8297b03181a3",
          "policyRef": "SYN-DEMAND-POLICY",
          "policyHash": "f58cf74ccd22d18e6a198f6a060bde7e3f6cf77ec4ed2fead168c5a5ccb5a949"
        }
      }
    ],
    "exams": [
      {
        "examDefId": "5",
        "rulesetId": "2",
        "examCode": "SYN-EXAM",
        "kind": "EXAM",
        "flowRole": "NORMAL",
        "fastingMode": "NONE",
        "minFastSec": null
      }
    ],
    "tasks": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "taskId": "40",
        "visitId": "3",
        "examDefId": "5",
        "occurrenceNo": "1",
        "variantCode": "GENERAL",
        "required": true,
        "selectionDecision": "SELECTED",
        "selectionEvidenceRef": null,
        "status": "PENDING",
        "sourceKind": "LIVE",
        "rowVersion": "1",
        "earliestStartSec": 0,
        "latestEndSec": 3600,
        "completedSec": null
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "taskId": "41",
        "visitId": "3",
        "examDefId": "5",
        "occurrenceNo": "2",
        "variantCode": "GENERAL",
        "required": true,
        "selectionDecision": "SELECTED",
        "selectionEvidenceRef": null,
        "status": "PENDING",
        "sourceKind": "LIVE",
        "rowVersion": "1",
        "earliestStartSec": 0,
        "latestEndSec": 3600,
        "completedSec": null
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "taskId": "42",
        "visitId": "3",
        "examDefId": "5",
        "occurrenceNo": "3",
        "variantCode": "GENERAL",
        "required": false,
        "selectionDecision": "UNDECIDED",
        "selectionEvidenceRef": null,
        "status": "PENDING",
        "sourceKind": "LIVE",
        "rowVersion": "1",
        "earliestStartSec": 0,
        "latestEndSec": 3600,
        "completedSec": null
      }
    ],
    "locations": [
      {
        "locationId": "10",
        "rulesetId": "2"
      },
      {
        "locationId": "11",
        "rulesetId": "2"
      }
    ],
    "stations": [
      {
        "checkpointId": "6",
        "rulesetId": "2",
        "locationId": "10",
        "source": {
          "reference": "SYN-STATION-6",
          "revision": "1",
          "contentHash": "f391ab52d7b330e6c0a2647d8884f95b805c1a2afbbfdfcc9acaa41fa67b2295",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "checkpointId": "7",
        "rulesetId": "2",
        "locationId": "11",
        "source": {
          "reference": "SYN-STATION-7",
          "revision": "1",
          "contentHash": "66bb31f1c2798c05fa4eefa75b22f63afd1f34eec7edd6d08d9465024c2ddda4",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "offerings": [
      {
        "offeringId": "8",
        "rulesetId": "2",
        "examDefId": "5",
        "checkpointId": "6",
        "durationSec": 105,
        "resourceDemand": 1,
        "sourceMinutes": null,
        "source": {
          "reference": "SYN-OFFERING-8",
          "revision": "1",
          "contentHash": "46ed825ae9d11f0566cf829614892fc1b77dd90a6fcaa6dc0d0332b450bd315b",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "offeringId": "9",
        "rulesetId": "2",
        "examDefId": "5",
        "checkpointId": "7",
        "durationSec": 105,
        "resourceDemand": 1,
        "sourceMinutes": null,
        "source": {
          "reference": "SYN-OFFERING-9",
          "revision": "1",
          "contentHash": "1d122b8dd855234a7df044e2a2f8427753490faae4d9389bd62b7b8a58e4fbae",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "capacityWindows": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "cpWindowId": "60",
        "calRev": "1",
        "checkpointId": "6",
        "startSec": 0,
        "endSec": 3600,
        "capacity": 1,
        "source": {
          "reference": "SYN-CAPACITY-60",
          "revision": "1",
          "contentHash": "26bf0c56c0142e0a2068a87b86af708261a25dc133b445c56aea5045e7e3d0d7",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "cpWindowId": "61",
        "calRev": "1",
        "checkpointId": "7",
        "startSec": 0,
        "endSec": 3600,
        "capacity": 1,
        "source": {
          "reference": "SYN-CAPACITY-61",
          "revision": "1",
          "contentHash": "237b93e0430f409ad032e5aded4588db3753f38acd3401c7141fbe4e640c93ab",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "effectiveOfferWindows": [
      {
        "offeringId": "8",
        "windowNo": "1",
        "startSec": 0,
        "endSec": 3600,
        "sourceWindowRefs": [
          "60"
        ]
      },
      {
        "offeringId": "9",
        "windowNo": "1",
        "startSec": 0,
        "endSec": 3600,
        "sourceWindowRefs": [
          "61"
        ]
      }
    ],
    "travelEdges": [
      {
        "travelId": "70",
        "fromLocationId": "10",
        "toLocationId": "10",
        "mobilityProfile": "WALK",
        "selectedSec": 0,
        "minSec": 0,
        "maxSec": 0,
        "source": {
          "reference": "SYN-TRAVEL-70",
          "revision": "1",
          "contentHash": "44d33a5cf53d884ca8c154f98960d4363961d9d5c008aac733b772227a331197",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "travelId": "71",
        "fromLocationId": "11",
        "toLocationId": "11",
        "mobilityProfile": "WALK",
        "selectedSec": 0,
        "minSec": 0,
        "maxSec": 0,
        "source": {
          "reference": "SYN-TRAVEL-71",
          "revision": "1",
          "contentHash": "5727675e134284e9c036309de0c726b32f74dfc34384050d2a14918d6d1858e8",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "travelId": "72",
        "fromLocationId": "10",
        "toLocationId": "11",
        "mobilityProfile": "WALK",
        "selectedSec": 45,
        "minSec": 45,
        "maxSec": 45,
        "source": {
          "reference": "SYN-TRAVEL-72",
          "revision": "1",
          "contentHash": "5e41440294a80a6e955fd9c1e86660789f2bcf0bc79fcc2fefea437e1cdd15c1",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "travelId": "73",
        "fromLocationId": "11",
        "toLocationId": "10",
        "mobilityProfile": "WALK",
        "selectedSec": 75,
        "minSec": 75,
        "maxSec": 75,
        "source": {
          "reference": "SYN-TRAVEL-73",
          "revision": "1",
          "contentHash": "23847922894986e3a2aa2843d5174583a73e3fdb7f314803bc82c833309a4ee1",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "constraints": [
      {
        "constraintId": "80",
        "type": "PRECEDENCE",
        "strength": "HARD",
        "fromTaskId": "40",
        "toTaskId": "41",
        "fromAnchor": "END",
        "toAnchor": "START",
        "minLagSec": 0,
        "maxLagSec": null,
        "source": {
          "reference": "SYN-HARD",
          "revision": "1",
          "contentHash": "afd5cc658fefcd0dbfda33e767ac678172a309b6077547b337e2505c7ad6b656",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "softPreferences": [
      {
        "preferenceId": "81",
        "type": "END_BY",
        "taskIds": [
          "41"
        ],
        "targetSec": 180,
        "source": {
          "reference": "SYN-SOFT",
          "revision": "1",
          "contentHash": "edf642bf839063e5ba4f776e7177c8331f497a9d0f58eaca0d06a64c98502d23",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "objective": {
      "policyRef": "SYN-OBJECTIVE",
      "direction": "MINIMIZE",
      "aggregation": "WEIGHTED_SUM",
      "components": [
        {
          "componentId": "MAKESPAN",
          "unit": "SECOND",
          "weight": "1"
        },
        {
          "componentId": "END_BY:81",
          "unit": "SECOND",
          "weight": "2"
        }
      ]
    },
    "locks": [],
    "initialObservationsComplete": true,
    "executionMode": "INITIAL_PENDING_ONLY",
    "run": {
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "runId": "900",
      "parentRunId": null,
      "requiredCapabilities": [
        "SECONDS",
        "OCCURRENCE",
        "CROSS_LOCATION_CANDIDATES",
        "PRECEDENCE",
        "CAPACITY_WINDOWS",
        "UNSELECTED_OPTIONAL_EXCLUSION"
      ],
      "solverLimits": {
        "wallTimeSec": 10,
        "numWorkers": 1,
        "randomSeed": 1
      }
    },
    "candidates": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "100",
        "runId": "900",
        "taskId": "40",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "8",
        "checkpointId": "6",
        "locationId": "10",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "101",
        "runId": "900",
        "taskId": "40",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "9",
        "checkpointId": "7",
        "locationId": "11",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "102",
        "runId": "900",
        "taskId": "41",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "8",
        "checkpointId": "6",
        "locationId": "10",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "103",
        "runId": "900",
        "taskId": "41",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "9",
        "checkpointId": "7",
        "locationId": "11",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      }
    ]
  }
}
```

## 9. 完整可解析的統一輸出 JSON

手工構造的可行候選示例，**不是實際求解／測試證據**。Task40為[0,105)，Task41為[160,265)，travel45秒、空檔55秒滿足；soft end-by180偏離85秒，以下目標應為265+2*85=435。Java尚未驗收且不發布，Python不得替Java填PASSED。bestBound未知故gap=null。

```json
{
  "contractVersion": "hc-scheduler/0.2-proposal",
  "correlationId": "SYN-REQUEST-1",
  "snapshotId": "SYN-SNAPSHOT-1",
  "inputHash": "38c5b454c3d6edfd8271edc93e89e428a017108fff6096371dca5bf60ceac4ae",
  "run": {
    "sessionId": "9007199254740993",
    "rulesetId": "2",
    "runId": "900",
    "calRev": "1",
    "baseStateRev": "7",
    "baseRevisionHash": "8fd56cfb31d9c4c859e640d3ad69ba3756cc63e35a9cc06ebe92c9d731e30b7f",
    "parentRunId": null
  },
  "resultStatus": "FEASIBLE",
  "solver": {
    "solveStatus": "FEASIBLE",
    "terminationReason": "UNSPECIFIED",
    "engine": "CP-SAT",
    "engineVersion": "SYN-ILLUSTRATION-NOT-EXECUTED",
    "objectiveValue": "435",
    "bestBound": null,
    "relativeGap": null,
    "gapFormula": "ABS_OBJ_BOUND_OVER_MAX_1_ABS_OBJ",
    "components": [
      {
        "componentId": "MAKESPAN",
        "value": "265",
        "weight": "1",
        "weightedValue": "265"
      },
      {
        "componentId": "END_BY:81",
        "value": "85",
        "weight": "2",
        "weightedValue": "170"
      }
    ]
  },
  "pythonCheck": {
    "status": "PASSED",
    "violations": []
  },
  "javaValidation": {
    "status": "NOT_RUN"
  },
  "acceptanceStatus": "PENDING_JAVA_VALIDATION",
  "publishStatus": "NOT_PUBLISHED",
  "assignments": [
    {
      "runId": "900",
      "taskId": "40",
      "visitId": "3",
      "candidateId": "100",
      "offeringId": "8",
      "checkpointId": "6",
      "locationId": "10",
      "orderNo": "1",
      "startSec": 0,
      "endSec": 105
    },
    {
      "runId": "900",
      "taskId": "41",
      "visitId": "3",
      "candidateId": "103",
      "offeringId": "9",
      "checkpointId": "7",
      "locationId": "11",
      "orderNo": "2",
      "startSec": 160,
      "endSec": 265
    }
  ],
  "omissions": [
    {
      "taskId": "42",
      "reason": "OPTIONAL_UNDECIDED"
    }
  ],
  "failure": null,
  "issues": [],
  "isOfficialSchedule": false
}
```

## 10. 尚待核定及實作順序

1. 雙方review本proposal欄位、ID與candidate責任、RFC8785 profile、capability與狀態gate。這不是正式API核定。
2. 先實作29的離線shared fixtures／schema／hash與adapter tests，再做合成秒模型；保留既有0.1原型與Java draft1測試，不修改Oracle。
3. 初版只INITIAL_PENDING_ONLY。完整execution／共享resource／lexicographic未定前需明確拒絕，不能自動降級。
4. 老師提供需求／variant／首末／HARD、容量／位置／mobility／travel、optional與目標政策；使用者決定alias／source registry／IdP／writer／部署／保留。正式snapshot provider與發布另案。
5. 所有結果先未發布候選；新契約／fixture通過都不啟用正式V2讀寫。Java F4C occurrence1等現有限制本輪未改，新DTO設計不宣稱既有登記已支援重訪。
