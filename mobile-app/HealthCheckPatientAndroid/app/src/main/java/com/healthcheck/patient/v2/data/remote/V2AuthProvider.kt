package com.healthcheck.patient.v2.data.remote

/**
 * 提供呼叫 V2 API 用的 Authorization 標頭值。
 *
 * 目前沒有經核定、可在 Android 實機安全使用的認證方式（後端文件：不可把本機 HTTP Basic 套到實機、不可改 bind 0.0.0.0），
 * 所以正式版只提供 [NoTrustedV2Auth]，回傳 null 代表「不要連線」。
 * 日後核定（例如 HTTPS + 裝置／使用者權杖）後，新增實作即可，不需要改畫面。
 * 憑證不得寫入 SharedPreferences 明文、BuildConfig、log 或 Git。
 */
fun interface V2AuthProvider {
    fun authorizationHeader(): String?
}

object NoTrustedV2Auth : V2AuthProvider {
    override fun authorizationHeader(): String? = null
}
