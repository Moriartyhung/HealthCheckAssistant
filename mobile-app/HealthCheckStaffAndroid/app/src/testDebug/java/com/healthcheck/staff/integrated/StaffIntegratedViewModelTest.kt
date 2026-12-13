package com.healthcheck.staff.integrated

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
import java.util.concurrent.CopyOnWriteArrayList

/** V2.2: one-click STAFF sign-in, the station view and the plain-language status; no confirmation codes. */
@OptIn(ExperimentalCoroutinesApi::class)
class StaffIntegratedViewModelTest {
    private lateinit var server: MockWebServer
    @Volatile private var status = "ACTIVE"
    @Volatile private var loginStatus = 200
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    private fun station() = """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","epochAt":"2099-01-02T00:00:00+08:00",
        "status":"$status","planVersion":"SYN-1","guidanceAvailable":${status == "ACTIVE"},
        "station":{"id":"S005","name":"合成身高體重站"},"assignments":[],"completedHere":0}"""

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val path = request.path.orEmpty()
                if (path.endsWith("/mobile/login")) {
                    return if (loginStatus != 200) MockResponse().setResponseCode(loginStatus).setBody("""{"code":"FEATURE_DISABLED"}""")
                    else MockResponse().setBody("""{"tokenType":"Bearer","accessToken":"tok-staff","expiresAt":"2099-01-02T08:00:00Z",
                        "role":"STAFF","subject":"synthetic-staff"}""")
                }
                if (request.getHeader("Authorization") != "Bearer tok-staff") return MockResponse().setResponseCode(401)
                return when {
                    path.endsWith("/mobile/directory") -> MockResponse().setBody("""{"dataClass":"SYNTHETIC",
                        "publicationStatus":"NOT_PUBLISHED","patientIds":["P001","P042"],"stations":[{"id":"S005","name":"合成身高體重站"}],
                        "sessionId":"904400101"}""")
                    path.endsWith("/mobile/stations/S005") -> MockResponse().setBody(station())
                    path == "/api/v2/sessions/904400101/plan-state" -> MockResponse().setBody("""{"sessionId":"904400101","revision":1,
                        "epochAt":"2099-01-02T00:00:00+08:00","active":{"version":"SYN-1","parentVersion":null,"runId":null,
                        "solverStatus":"OPTIMAL","javaValidation":"PASSED","slots":[]},"planBasis":0,"replanPending":false,
                        "completed":[],"inProgress":[]}""")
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

    @Test fun signsInWithOneClickAndShowsTheStationInPlainWords() {
        val vm = StaffIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString())
        await { vm.state.value.connected }
        assertEquals(2, vm.state.value.patientCount)
        assertTrue(vm.state.value.planStore)
        vm.selectStation("s005")
        await { vm.state.value.station != null }
        val station = vm.state.value.station!!
        assertEquals("依目前的健檢排程", guidance(station.status, station.guidanceAvailable, station.errorCode).message)
        assertTrue(requests.none { it.getHeader("Authorization")?.startsWith("Basic ") == true })
        assertTrue(requests.none { it.path.orEmpty().contains("/ws1") || it.path.orEmpty().contains("/ws2") })
        vm.disconnect()
        assertEquals(StaffIntegratedState(), vm.state.value)
    }

    @Test fun noCommandIsOfferedWhileTheScheduleIsAdjusting() {
        status = "REPLANNING"
        val vm = StaffIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString())
        await { vm.state.value.connected }
        vm.selectStation("S005")
        await { vm.state.value.station != null }
        assertFalse(vm.state.value.commandsOpen)
        val station = vm.state.value.station!!
        assertEquals("正在調整排程，暫停下一站指引", guidance(station.status, station.guidanceAvailable, station.errorCode).message)
    }

    @Test fun explainsWhenOneClickLoginIsNotEnabled() {
        loginStatus = 404
        val vm = StaffIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString())
        await { vm.state.value.error != null }
        assertFalse(vm.state.value.connected)
        assertEquals("一鍵登入尚未啟用，請以一鍵登入模式啟動服務", vm.state.value.error)
        assertNull(vm.state.value.station)
    }
}
