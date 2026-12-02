package com.healthcheck.patient.integrated

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Credentials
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

/** V2.1 U1: the Patient App logs in as the synthetic patient itself and reads only `integrated/mobile/me`. */
@OptIn(ExperimentalCoroutinesApi::class)
class PatientIntegratedViewModelTest {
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
                val path = request.path.orEmpty()
                val auth = request.getHeader("Authorization")
                return when {
                    path != "/api/v2/scheduler-demo/integrated/mobile/me" -> MockResponse().setResponseCode(404)
                    auth == Credentials.basic("P001", "shared-demo-pass", Charsets.UTF_8) ->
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
        vm.connect(server.url("/").toString(), " p001 ", "shared-demo-pass")
        await { vm.state.value.connected }
        assertEquals("P001", vm.state.value.patientId)
        assertEquals("P001", vm.state.value.view?.patientId)
        val request = server.takeRequest()
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/me", request.path)
        failPatients = true
        kotlinx.coroutines.runBlocking { vm.refresh() }
        assertNull(vm.state.value.view)
        assertEquals("本機排程展示尚未啟用", vm.state.value.error)
        vm.disconnect()
        assertEquals(PatientIntegratedState(), vm.state.value)
    }

    @Test fun aWrongPasswordStaysLoggedOut() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "P001", "wrong")
        await { vm.state.value.error != null }
        assertFalse(vm.state.value.connected)
        assertNull(vm.state.value.view)
        assertEquals("受檢者代碼或展示密碼錯誤", vm.state.value.error)
    }

    @Test fun nonPatientAccountsAndMissingPasswordsNeverCallTheServer() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "synthetic", "shared-demo-pass")
        assertEquals("請輸入受檢者代碼（例如 P001）與展示密碼", vm.state.value.error)
        vm.connect(server.url("/").toString(), "P001", "")
        vm.connect(server.url("/").toString(), "../P001", "shared-demo-pass")
        assertFalse(vm.state.value.connected)
        assertEquals(0, server.requestCount)
    }
}
