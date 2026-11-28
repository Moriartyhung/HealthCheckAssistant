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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
                return when {
                    path.endsWith("/mobile/directory") -> MockResponse().setBody(
                        """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","patientIds":["P001","P002"],"stations":[]}""")
                    failPatients -> MockResponse().setResponseCode(503).setBody("""{"code":"FEATURE_DISABLED"}""")
                    path.contains("/mobile/patients/") -> MockResponse().setBody(view(path.substringAfterLast('/')))
                    else -> MockResponse().setResponseCode(404)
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

    @Test fun switchingVisitsClearsThePreviousVisitAndFailuresHideGuidance() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "synthetic", "test-secret")
        await { vm.state.value.connected }
        assertEquals(listOf("P001", "P002"), vm.state.value.patientIds)
        vm.select("p001")
        await { vm.state.value.view?.patientId == "P001" }
        vm.select("P002")
        assertEquals("P002", vm.state.value.patientId)
        assertTrue(vm.state.value.view == null || vm.state.value.view?.patientId == "P002")
        await { vm.state.value.view?.patientId == "P002" }
        failPatients = true
        kotlinx.coroutines.runBlocking { vm.refresh("P002") }
        assertNull(vm.state.value.view)
        assertEquals("本機排程展示尚未啟用", vm.state.value.error)
        vm.disconnect()
        assertEquals(PatientIntegratedState(), vm.state.value)
    }

    @Test fun invalidCodesAndMissingCredentialsNeverCallTheServer() {
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "synthetic", "")
        assertEquals("請輸入本機展示帳號與密碼", vm.state.value.error)
        vm.select("../P001")
        assertNull(vm.state.value.patientId)
        assertEquals(0, server.requestCount)
    }
}
