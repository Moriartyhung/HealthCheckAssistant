package com.healthcheck.patient.integrated

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Debug-only client for the local 100-visit synthetic scheduling demo (SYNTHETIC / NOT_PUBLISHED).
 *
 * V2.1 U1: the patient logs in with its own synthetic account (P001…) and the shared demo password and reads only
 * `GET integrated/mobile/me`; the server picks the visit from the login. There is no roster and no visit id to pass.
 *
 * It uses the same local Basic login, roles, loopback rule and CSRF token as the Web demo, sends the fixed
 * Android client header and never an Origin. Credentials and the CSRF cookie live only in memory, and no
 * HTTP logging interceptor is installed so the Authorization header never reaches logcat.
 */
class IntegratedDemoClient(
    baseUrl: String,
    account: String,
    password: String,
    transport: OkHttpClient = DEFAULT_TRANSPORT,
) {
    private val base: HttpUrl = baseUrl.toHttpUrl()
    private val account = account
    private val authorization = Credentials.basic(account, password, Charsets.UTF_8)
    private val http = transport.newBuilder().cookieJar(MemoryCookieJar()).build()

    /** The logged-in patient's own visit; a response for any other patient is refused. */
    suspend fun me(): MobilePatient {
        val view = get("integrated/mobile/me", MobilePatient::class.java)
        if (!view.synthetic() || view.patientId != account) throw IntegratedDemoException(0, "INVALID_RESPONSE")
        return view
    }

    suspend fun station(stationId: String): MobileStation {
        val view = get("integrated/mobile/stations/${checkedId(stationId)}", MobileStation::class.java)
        if (!view.synthetic() || view.station?.id != stationId) throw IntegratedDemoException(0, "INVALID_RESPONSE")
        return view
    }

    suspend fun check(patientId: String, stationId: String, planVersion: String): CheckReply =
        post("integrated/mobile/ws1", CheckReply::class.java, mapOf(
            "X-HC-Demo-Patient" to checkedId(patientId), "X-HC-Demo-Station" to checkedId(stationId),
            "X-HC-Demo-Plan-Version" to checkedId(planVersion)))

    suspend fun complete(code: String, patientId: String, stationId: String, planVersion: String): CompleteReply =
        post("integrated/mobile/ws2", CompleteReply::class.java, mapOf(
            "X-HC-Demo-Code" to checkedId(code), "X-HC-Demo-Patient" to checkedId(patientId),
            "X-HC-Demo-Station" to checkedId(stationId), "X-HC-Demo-Plan-Version" to checkedId(planVersion)))

    private suspend fun <T> get(path: String, type: Class<T>): T = execute(request(path).get().build(), type)

    private suspend fun <T> post(path: String, type: Class<T>, headers: Map<String, String>): T {
        val token = execute(request("csrf").get().build(), CsrfToken::class.java).token
            ?.takeIf { it.isNotBlank() } ?: throw IntegratedDemoException(0, "INVALID_RESPONSE")
        val builder = request(path).header("X-HC-SCHEDULER-CSRF", token).post(ByteArray(0).toRequestBody(null))
        headers.forEach { (name, value) -> builder.header(name, value) }
        return execute(builder.build(), type)
    }

    private fun request(path: String) = Request.Builder()
        .url(base.resolve("api/v2/scheduler-demo/$path") ?: throw IntegratedDemoException(0, "INVALID_INPUT"))
        .header("Authorization", authorization)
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
        private val ID = Regex("[A-Za-z0-9-]{1,96}")
        private val CODE = Regex("[A-Z0-9_]{1,64}")
        private val GSON = Gson()
        private val DEFAULT_TRANSPORT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

        private val PATIENT = Regex("P[0-9]{3}")

        fun validId(value: String): Boolean = ID.matches(value)

        /** Synthetic patient account names, exactly as the server accepts them. */
        fun patientAccount(value: String): Boolean = PATIENT.matches(value)

        private fun checkedId(value: String): String =
            value.takeIf(::validId) ?: throw IntegratedDemoException(0, "INVALID_INPUT")
    }
}

/** Holds the CSRF cookie for this connection only; nothing is written to disk. */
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
            code == "OFFLINE" -> "無法連線到本機展示服務，請確認後端已啟動（模擬器使用 http://10.0.2.2:8080/）"
            code == "INVALID_RESPONSE" -> "展示服務回應格式不符，已停止顯示"
            code == "INVALID_INPUT" -> "代碼格式不正確"
            status == 401 -> "受檢者代碼或展示密碼錯誤"
            status == 403 -> "拒絕存取：請以受檢者帳號登入本機合成展示"
            status == 503 -> "本機排程展示尚未啟用"
            code == "PATIENT_NOT_FOUND" -> "找不到此合成受檢者"
            code == "STATION_NOT_FOUND" -> "找不到此展示站點"
            code == "STALE_PLAN" -> "排程版本已更新，請重新查詢後再操作"
            code == "PLAN_NOT_ACTIVE" -> "排程正在重排或尚未套用，暫停操作"
            code == "CODE_ALREADY_USED" -> "確認碼已使用，請勿重複送出"
            code == "CONFIRMATION_MISMATCH" -> "確認碼不屬於目前的受檢者或站點"
            status == 404 -> "找不到資料"
            status == 409 -> "展示狀態已變更，請重新查詢"
            else -> "展示服務暫時無法使用（HTTP $status）"
        }
}
