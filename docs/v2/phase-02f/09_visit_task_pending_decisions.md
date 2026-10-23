# Phase 02F-2：尚未解決的授權與業務問題

日期：2026-10-23（Asia/Taipei）。本輪兩個GET已實作，正常產品預設拒絕全部病人存取；下列缺口沒有用Demo特例掩蓋。

## 優先：可信scope來源

現有v2-local-dev Basic身分只知道帳號與角色，沒有可信的病人／場次grant。本輪新增可測試VisitScopeResolver與不可變成對scope，正式DenyAllVisitScopeResolver仍永遠回空。沒有新增環境grant白名單、全讀角色、前端自報scope或自動授權給V2_READ。原F1／定義唯讀API不受此限制變更。

下一輪需核定：誰能授予／撤銷哪些session/patient pair、身份不可混用的綁定、拒絕預設／有效期、稽核與撤權策略，以及部署時如何以核可adapter取代預設resolver。不可僅根據病人ID在畫面出現、PREVIEW、HTTP header或任意query就授權。沒有實作可信adapter前，不能承諾真API的Visit/Task能回200。

正式多使用者登入、HTTPS、Web/Android角色與病人自身存取模式都未核定；本機Basic不等於醫護或受檢者正式身分。scope最多256個pair只是本輪明確資源界限，未設更大量授權的機制，不允許靜默截斷或退回全讀。

## 業務與資料

- 正式資料尚無非空Visit可供本輪驗收；非空／跨場測試全用合成fixture，不建立受檢者。日後真庫非空驗收與Oracle SQL解析／權限需另行授權，不能以Mock替代。
- 原F1需求來源追溯、首末required補齊核可、個人套組／資格／MRI variant與寫入互斥未完成，仍禁止建立Visit/Task。
- 本輪只提供兩個列表GET；Visit detail、progress彙總、病人姓名顯示、查詢篩選、更多欄位與角色導覽需另行設計，不把前端Demo已有畫面當後端已支援。
- occurrenceNo已在本輪正式GET採string，避免32bit溢位；Execution attemptNo仍是草案，沒有新增Execution DTO。
- archived資料保留與可見性、個資保存／下載／cache政策及跨場角色治理仍需業務核定；本輪安全限制為有scope並具PREVIEW才可看非公開／歷史資源。
- V1/V2共享PATIENT與未改造writer風險未消除；本輪純讀不接管、不投影、不宣稱HC_COMPAT_SCOPE已防雙寫。
- 規則G01核可、日曆／容量／可信站點／TTL與V2.1排程仍未完成；readiness與V2_DRAFT_SESSION_WRITE_ENABLED維持原限制。

## Claude協作資料

Claude完整Web／Android設計及原15題尚未在本輪來源中提供；仍需原稿、版本、各題原文／既有答覆與核定者。08正式契約只涵蓋本輪已做GET，不代表替原15題全部作答。前端可先讀schema與合成JSON，不降低授權來接Demo。

## 本輪停止點

不連正式Oracle、不Migration、不新增／修改／刪除Visit/Task、不修改V1／React／Android、不開啟營運寫入、不commit／push／PR。既有三份未提交F1文件備份且內容保留；新F2成果同樣未提交，待人工確認。
