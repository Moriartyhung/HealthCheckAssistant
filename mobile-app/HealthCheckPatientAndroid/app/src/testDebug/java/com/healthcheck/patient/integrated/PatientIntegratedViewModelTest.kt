package com.healthcheck.patient.integrated

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** V2.2: the Patient App signs in with one click as the patient itself and reads only `integrated/mobile/me`. */
@OptIn(ExperimentalCoroutinesApi::class)
class PatientIntegratedViewModelTest {
    private val KNOWN = listOf("P001")
    private lateinit var server: MockWebServer
    @Volatile private var failPatients = false

    private fun view(id: String, status: String = "ACTIVE") = """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED",
        "epochAt":"2099-01-02T00:00:00+08:00","status":"$status","planVersion":"SYN-1","guidanceAvailable":${status == "ACTIVE"},
        "patientId":"$id","patientName":"合成受檢者","completedCount":0,"totalCount":5,"next":null,"exams":[],
        "declinedOptional":[],"solverStatus":null,"javaValidation":null}"""

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/api/v2/scheduler-demo/integrated/mobile/login") {
                    val patientId = Regex("\"patientId\":\"(P[0-9]{3})\"").find(request.body.readUtf8())?.groupValues?.get(1)
                    return if (request.getHeader("X-HC-Demo-Login") != "synthetic" || patientId == null)
                        MockResponse().setResponseCode(403).setBody("""{"code":"FORBIDDEN"}""")
                    else if (patientId !in KNOWN) MockResponse().setResponseCode(404).setBody("""{"code":"PATIENT_NOT_FOUND"}""")
                    else MockResponse().setBody("""{"tokenType":"Bearer","accessToken":"tok-$patientId","expiresAt":"2099-01-02T08:00:00Z","role":"PATIENT","subject":"$patientId"}""")
                }
                val path = request.path.orEmpty()
                val auth = request.getHeader("Authorization")
                return when {
                    path != "/api/v2/scheduler-demo/integrated/mobile/me" -> MockResponse().setResponseCode(404)
                    auth == "Bearer tok-P001" ->
                        if (failPatients) MockResponse().setResponseCode(503).setBody("""{"code":"FEATURE_DISABLED"}""")
                        else MockResponse().setBody(view("P001"))
                    else -> MockResponse().setResponseCode(401).setBody("""{"code":"UNAUTHENTICATED"}""")
                }
            }
        }
        server.start()
    }

    @After fun stop() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test fun logsInAsThePatientAndReadsOnlyItsOwnVisit() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), " p001 ")
        await { vm.state.value.connected }
        assertEquals("P001", vm.state.value.patientId)
        assertEquals("P001", vm.state.value.view?.patientId)
        val login = server.takeRequest()
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/login", login.path)
        assertEquals("android-synthetic", login.getHeader("X-HC-Demo-Client"))
        assertNull(login.getHeader("Origin"))
        val request = server.takeRequest()
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/me", request.path)
        assertEquals("Bearer tok-P001", request.getHeader("Authorization"))
        failPatients = true
        kotlinx.coroutines.runBlocking { vm.refresh() }
        assertNull(vm.state.value.view)
        assertEquals("健檢服務尚未啟用", vm.state.value.error)
        vm.disconnect()
        assertEquals(PatientIntegratedState(), vm.state.value)
    }

    @Test fun anUnknownPatientStaysLoggedOut() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "P404")
        await { vm.state.value.error != null }
        assertFalse(vm.state.value.connected)
        assertNull(vm.state.value.view)
        assertEquals("找不到這位受檢者，請確認代碼", vm.state.value.error)
    }

    @Test fun invalidPatientCodesNeverCallTheServer() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "synthetic")
        assertEquals("請輸入受檢者代碼（例如 P001）", vm.state.value.error)
        vm.connect(server.url("/").toString(), "")
        vm.connect(server.url("/").toString(), "../P001")
        assertFalse(vm.state.value.connected)
        assertEquals(0, server.requestCount)
    }
}
