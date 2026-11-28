package com.healthcheck.staff.integrated

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class StaffIntegratedViewModelTest {
    private lateinit var server: MockWebServer
    @Volatile private var version = "SYN-1"
    @Volatile private var status = "ACTIVE"
    private val posts = CopyOnWriteArrayList<RecordedRequest>()

    private fun station() = """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","epochAt":"2099-01-02T00:00:00+08:00",
        "status":"$status","planVersion":"$version","guidanceAvailable":${status == "ACTIVE"},
        "station":{"id":"S005","name":"合成身高體重站"},"assignments":[],"completedHere":0}"""

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (request.method == "POST") posts.add(request)
                return when {
                    path.endsWith("/mobile/directory") -> MockResponse().setBody("""{"dataClass":"SYNTHETIC",
                        "publicationStatus":"NOT_PUBLISHED","patientIds":["P001","P042"],"stations":[{"id":"S005","name":"合成身高體重站"}]}""")
                    path.endsWith("/csrf") -> MockResponse().setBody("""{"token":"tok"}""")
                        .addHeader("Set-Cookie", "HC_V2_SCHEDULER_CSRF=c; Path=/api/v2/scheduler-demo")
                    path.endsWith("/mobile/stations/S005") -> MockResponse().setBody(station())
                    path.endsWith("/mobile/ws1") -> MockResponse().setBody("""{"allowed":true,"message":"可以進行展示檢查",
                        "examName":"身高體重","remainingExams":[],"code1":"code-1"}""")
                    path.endsWith("/mobile/ws2") -> MockResponse().setBody("""{"success":true,"message":"展示檢查完成狀態已更新"}""")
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

    private fun connected(): StaffIntegratedViewModel {
        val vm = StaffIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "synthetic", "test-secret")
        await { vm.state.value.connected }
        vm.selectStation("s005")
        await { vm.state.value.station?.planVersion == version }
        vm.setPatient("P042")
        return vm
    }

    @Test fun confirmationFromAReplacedPlanVersionCannotComplete() {
        val vm = connected()
        vm.check()
        await { vm.state.value.confirmation != null }
        assertNotNull(vm.state.value.usableConfirmation)
        assertEquals("SYN-1", posts.single().getHeader("X-HC-Demo-Plan-Version"))
        version = "SYN-2"
        runBlocking { vm.refresh("S005") }
        assertNull(vm.state.value.usableConfirmation)
        vm.complete()
        assertEquals("排程版本已更新，請重新判斷資格", vm.state.value.error)
        assertEquals(1, posts.size)
    }

    @Test fun completionUsesTheIssuedCodeVersionAndVisitThenClearsTheConfirmation() {
        val vm = connected()
        vm.check()
        await { vm.state.value.usableConfirmation != null }
        vm.complete()
        await { vm.state.value.success != null }
        val ws2 = posts.last()
        assertEquals("code-1", ws2.getHeader("X-HC-Demo-Code"))
        assertEquals("P042", ws2.getHeader("X-HC-Demo-Patient"))
        assertEquals("S005", ws2.getHeader("X-HC-Demo-Station"))
        assertEquals("SYN-1", ws2.getHeader("X-HC-Demo-Plan-Version"))
        assertNull(vm.state.value.confirmation)
        assertTrue(vm.state.value.success!!.contains("重新排程"))
    }

    @Test fun noCommandIsSentWhileTheScheduleIsReplanning() {
        status = "REPLANNING"
        val vm = connected()
        vm.check()
        assertEquals("正在重新排程，暫停下一站指引", vm.state.value.error)
        assertTrue(posts.isEmpty())
    }
}
