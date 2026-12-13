package com.healthcheck.patient.integrated

import com.google.gson.Gson
import com.google.gson.JsonParser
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
 * V2.2: one-click login. The patient code is sent once to `integrated/mobile/login` (role PATIENT); the server binds the
 * returned Bearer token to that patient, and `integrated/mobile/me` only ever returns that patient's visit. There is no
 * password. A 401 (expired token or restarted service) logs in again once and repeats the read.
 *
 * Every request sends the fixed Android client header and never an Origin. The token lives only in memory, and no HTTP
 * logging interceptor is installed so the Authorization header never reaches logcat.
 */
class IntegratedDemoClient(
    baseUrl: String,
    account: String,
    transport: OkHttpClient = DEFAULT_TRANSPORT,
) {
    private val base: HttpUrl = baseUrl.toHttpUrl()
    private val account = account.also { if (!patientAccount(it)) throw IntegratedDemoException(0, "INVALID_INPUT") }
    private val http = transport.newBuilder().cookieJar(MemoryCookieJar()).build()

    @Volatile
    private var token: String? = null

    /** One-click login for this patient; replaces any previous token. */
    suspend fun login() {
        val body = GSON.toJson(mapOf("role" to "PATIENT", "patientId" to account))
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(base.resolve("api/v2/scheduler-demo/integrated/mobile/login") ?: throw IntegratedDemoException(0, "INVALID_INPUT"))
            .header(CLIENT_HEADER, CLIENT_VALUE)
            .header(LOGIN_HEADER, LOGIN_VALUE)
            .header("Accept", "application/json")
            .post(body)
            .build()
        val reply = execute(request, LoginReply::class.java)
        if (reply.tokenType != "Bearer" || reply.accessToken.isNullOrBlank() || reply.role != "PATIENT" || reply.subject != account) {
            throw IntegratedDemoException(0, "INVALID_RESPONSE")
        }
        token = reply.accessToken
    }

    /** The logged-in patient's own visit; a response for any other patient is refused. */
    suspend fun me(): MobilePatient {
        val view = authorized { get("integrated/mobile/me", MobilePatient::class.java) }
        if (!view.synthetic() || view.patientId != account) throw IntegratedDemoException(0, "INVALID_RESPONSE")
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
        .header("Authorization", "Bearer " + (token ?: throw IntegratedDemoException(401, "UNAUTHENTICATED")))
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

        private val PATIENT = Regex("P[0-9]{3}")

        fun validId(value: String): Boolean = ID.matches(value)

        /** Patient codes, exactly as the server accepts them. */
        fun patientAccount(value: String): Boolean = PATIENT.matches(value)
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
            code == "INVALID_INPUT" -> "受檢者代碼格式不正確（例如 P001）"
            code == "PATIENT_NOT_FOUND" -> "找不到這位受檢者，請確認代碼"
            status == 404 && code == "FEATURE_DISABLED" -> "一鍵登入尚未啟用，請以一鍵登入模式啟動服務"
            status == 401 -> "登入已逾時，請重新登入"
            status == 403 -> "此裝置無法存取，請確認連線位址"
            status == 503 -> "健檢服務尚未啟用"
            status == 404 -> "找不到資料"
            status == 409 -> "排程狀態已變更，請稍候"
            else -> "健檢服務暫時無法使用（HTTP $status）"
        }
}
