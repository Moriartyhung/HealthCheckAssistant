package com.healthcheck.patient.v2.data

import java.io.IOException

/**
 * V2 統一錯誤（與 Web 的 V2ApiError 對應）。畫面只顯示 [title]／[userMessage]，不顯示後端原始內容。
 */
sealed class V2Error(val title: String, val userMessage: String) : Exception(userMessage) {
    /** Android 尚無經核定的可信認證（不可沿用本機 HTTP Basic），正式 API 不啟用。 */
    class AuthUnavailable : V2Error("正式 API 未啟用", "Android 尚無經核定的 V2 認證方式（不可使用本機 HTTP Basic），正式 API 暫不連線。")
    /** 規劃中、後端尚未實作的端點；不送請求、不假裝成功。 */
    class NotImplemented(val endpoint: String) : V2Error("API 尚未提供", "後端尚未提供此 API（$endpoint），等待 Phase 02F-2／02F-3。")
    class Invalid : V2Error("輸入錯誤", "輸入格式不正確，請檢查後再試。")
    class Unauthenticated : V2Error("尚未認證", "尚未登入或認證已失效，請重新登入。")
    class Forbidden : V2Error("權限不足", "目前帳號沒有執行此操作的權限。")
    class NotFound : V2Error("找不到資料", "找不到指定的資料，可能已被刪除或識別碼錯誤。")
    class Conflict(val code: String?) : V2Error("資料衝突", "資料已被其他人更新或目前狀態不允許此操作，請重新整理後再試。")
    class Unprocessable(val code: String?) : V2Error("資料不符合條件", "資料不完整或不符合目前的業務條件，請檢查後再送出。")
    class Server(val status: Int) : V2Error("伺服器錯誤", "V2 服務暫時無法使用，請稍後再試。")
    class Offline : V2Error("網路離線", "無法連線到伺服器，請確認網路連線後重試。")

    companion object {
        fun fromStatus(status: Int, code: String? = null): V2Error = when (status) {
            400 -> Invalid()
            401 -> Unauthenticated()
            403 -> Forbidden()
            404 -> NotFound()
            409 -> Conflict(code)
            422 -> Unprocessable(code)
            else -> Server(status)
        }

        fun from(t: Throwable): V2Error = when (t) {
            is V2Error -> t
            is IOException -> Offline()
            else -> Server(-1)
        }
    }
}
