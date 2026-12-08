package com.healthcheck.staff.integrated

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.healthcheck.staff.v2.data.remote.V2AuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Debug-only client for the local synthetic scheduling session.
 *
 * V2.2: one-click login as STAFF (`integrated/mobile/login`, no password). The Bearer token is used for the station,
 * patient and directory reads here and, through [authorizationHeader], for the plan-store start／complete commands.
 * A 401 (expired token or restarted service) logs in again once and repeats the read.
 *
 * Every request sends the fixed Android client header and never an Origin. The token lives only in memory, and no HTTP
 * logging interceptor is installed so the Authorization header never reaches logcat.
 */
class IntegratedDemoClient(
    baseUrl: String,
    transport: OkHttpClient = DEFAULT_TRANSPORT,
) : V2AuthProvider {
    private val base: HttpUrl = baseUrl.toHttpUrl()
    private val http = transport.newBuilder().cookieJar(MemoryCookieJar()).build()

    @Volatile
    private var token: String? = null

    /** The current `Bearer` value for the plan-store repository; null before login. */
    override fun authorizationHeader(): String? = token?.let { "Bearer $it" }

    /** One-click login as station staff; replaces any previous token. */
    suspend fun login() {
        val body = GSON.toJson(mapOf("role" to "STAFF")).toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(base.resolve("api/v2/scheduler-demo/integrated/mobile/login") ?: throw IntegratedDemoException(0, "INVALID_INPUT"))
            .header(CLIENT_HEADER, CLIENT_VALUE)
            .header(LOGIN_HEADER, LOGIN_VALUE)
            .header("Accept", "application/json")
            .post(body)
            .build()
        val reply = execute(request, LoginReply::class.java)
        if (reply.tokenType != "Bearer" || reply.accessToken.isNullOrBlank() || reply.role != "STAFF") {
            throw IntegratedDemoException(0, "INVALID_RESPONSE")
        }
        token = reply.accessToken
    }

    suspend fun directory(): MobileDirectory = authorized { get("integrated/mobile/directory", MobileDirectory::class.java) }
        .also { if (!it.synthetic()) throw IntegratedDemoException(0, "INVALID_RESPONSE") }

    suspend fun patient(patientId: String): MobilePatient {
        val view = authorized { get("integrated/mobile/patients/${checkedId(patientId)}", MobilePatient::class.java) }
        if (!view.synthetic() || view.patientId != patientId) throw IntegratedDemoException(0, "INVALID_RESPONSE")
        return view
    }

    suspend fun station(stationId: String): MobileStation {
        val view = authorized { get("integrated/mobile/stations/${checkedId(stationId)}", MobileStation::class.java) }
        if (!view.synthetic() || view.station?.id != stationId) throw IntegratedDemoException(0, "INVALID_RESPONSE")
        return view
    }

    private suspend fun <T> authorized(read: suspend () -> T): T {
        if (token == null) login()
        return try {
            read()
        } catch (e: IntegratedDemoException) {
            if (e.status != 401) throw e
            token = null
            login()
            read()
        }
    }

    private suspend fun <T> get(path: String, type: Class<T>): T = execute(request(path).get().build(), type)

    private fun request(path: String) = Request.Builder()
        .url(base.resolve("api/v2/scheduler-demo/$path") ?: throw IntegratedDemoException(0, "INVALID_INPUT"))
        .header("Authorization", authorizationHeader() ?: throw IntegratedDemoException(401, "UNAUTHENTICATED"))
        .header(CLIENT_HEADER, CLIENT_VALUE)
        .header("Accept", "application/json")

    private suspend fun <T> execute(request: Request, type: Class<T>): T = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IntegratedDemoException(response.code, errorCode(body))
                try {
                    GSON.fromJson(body, type) ?: throw IntegratedDemoException(0, "INVALID_RESPONSE")
                } catch (e: RuntimeException) {
                    throw IntegratedDemoException(0, "INVALID_RESPONSE")
                }
            }
        } catch (e: IOException) {
            throw IntegratedDemoException(0, "OFFLINE")
        }
    }

    private fun errorCode(body: String): String? = try {
        JsonParser.parseString(body).asJsonObject.get("code")?.asString?.takeIf { CODE.matches(it) }
    } catch (_: Exception) {
        null
    }

    companion object {
        const val CLIENT_HEADER = "X-HC-Demo-Client"
        const val CLIENT_VALUE = "android-synthetic"
        const val LOGIN_HEADER = "X-HC-Demo-Login"
        const val LOGIN_VALUE = "synthetic"
        private val ID = Regex("[A-Za-z0-9-]{1,96}")
        private val CODE = Regex("[A-Z0-9_]{1,64}")
        private val GSON = Gson()
        private val DEFAULT_TRANSPORT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

        fun validId(value: String): Boolean = ID.matches(value)

        private fun checkedId(value: String): String =
            value.takeIf(::validId) ?: throw IntegratedDemoException(0, "INVALID_INPUT")
    }
}

/** One-click login reply; only the token is kept, in memory. */
data class LoginReply(val tokenType: String?, val accessToken: String?, val expiresAt: String?, val role: String?, val subject: String?)

/** Holds any cookie for this connection only; nothing is written to disk. */
private class MemoryCookieJar : CookieJar {
    private val cookies = mutableListOf<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { cookie -> this.cookies.removeAll { it.name == cookie.name }; this.cookies.add(cookie) }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }
}

class IntegratedDemoException(val status: Int, val code: String?) : Exception(code ?: "HTTP $status") {
    /** User-facing text; backend messages are not shown verbatim. */
    val text: String
        get() = when {
            code == "OFFLINE" -> "無法連線到健檢服務，請確認服務已啟動（模擬器使用 http://10.0.2.2:8080/）"
            code == "INVALID_RESPONSE" -> "服務傳回無法辨識的資料，已停止顯示"
            code == "INVALID_INPUT" -> "代碼格式不正確"
            status == 404 && code == "FEATURE_DISABLED" -> "一鍵登入尚未啟用，請以一鍵登入模式啟動服務"
            status == 401 -> "登入已逾時，請重新登入"
            status == 403 -> "此裝置無法存取，請確認連線位址"
            status == 503 -> "健檢服務尚未啟用"
            code == "PATIENT_NOT_FOUND" -> "找不到這位受檢者，請確認代碼"
            code == "STATION_NOT_FOUND" -> "找不到這個檢查站，請確認代碼"
            code == "STALE_PLAN" -> "排程已更新，請重新查詢後再操作"
            code == "PLAN_NOT_ACTIVE" -> "排程調整中或尚未套用，暫停操作"
            status == 404 -> "找不到資料"
            status == 409 -> "排程狀態已變更，請重新查詢"
            else -> "健檢服務暫時無法使用（HTTP $status）"
        }
}
