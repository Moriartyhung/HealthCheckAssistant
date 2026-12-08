package com.healthcheck.staff.v2.data.remote

import com.google.gson.JsonParser
import com.healthcheck.staff.v2.data.V2Error
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** 建立 V2 Retrofit 介面；不加 HTTP log，避免把 Authorization 寫進 logcat。 */
object V2ApiFactory {
    /** readTimeoutSeconds：V2.1 M1 的 P5 要等伺服器求解與驗算，呼叫端可以放寬讀取逾時。 */
    fun <T> create(baseUrl: String, type: Class<T>, readTimeoutSeconds: Long = 15): T = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(readTimeoutSeconds, TimeUnit.SECONDS).build())
        .addConverterFactory(GsonConverterFactory.create(v2ContractGson()))
        .build()
        .create(type)
}

/** 執行一次呼叫並把 HTTP 狀態／網路錯誤轉成 [V2Error]；只取 V2ErrorResponse.code，不保留後端原始訊息。 */
internal suspend fun <T> v2Call(block: suspend () -> Response<T>): T {
    val response = try {
        block()
    } catch (e: IOException) {
        throw V2Error.Offline()
    }
    if (response.isSuccessful) return response.body() ?: throw V2Error.Server(response.code())
    val code = try {
        response.errorBody()?.string()?.let { JsonParser.parseString(it).asJsonObject.get("code")?.asString }
            ?.takeIf { it.matches(Regex("[A-Z0-9_]{1,64}")) }
    } catch (_: Exception) {
        null
    }
    throw V2Error.fromStatus(response.code(), code)
}
