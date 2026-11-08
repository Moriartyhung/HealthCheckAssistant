package com.healthcheck.patient.v2

import com.healthcheck.patient.v2.data.remote.PatientV2Api
import com.healthcheck.patient.v2.data.*
import com.healthcheck.patient.v2.data.remote.*
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import retrofit2.http.GET
import org.junit.Assert.*
import org.junit.Test
import retrofit2.http.Query

class VisitTaskReadContractTest {
    @Test fun visitAndTaskQueriesOnlyUseBackendPaging() {
        listOf("listVisits", "listTasks").forEach { name ->
            val method = PatientV2Api::class.java.methods.single { it.name == name }
            val queries = method.parameterAnnotations.flatMap { it.filterIsInstance<Query>() }.map { it.value }
            assertEquals(listOf("page", "size"), queries)
        }
    }

    private val gson = v2ContractGson()
    private val context = V2ReadContext("9007199254740993", "9007199254740994", "fixture-rules")
    private fun fixture(name: String) = java.io.File("../../../docs/v2/phase-02f/examples/phase02f2-$name.json").readText()
    private fun visits() = gson.fromJson(fixture("visit-list"), V2VisitPage::class.java)
    private fun tasks() = gson.fromJson(fixture("task-list"), V2TaskPage::class.java)
    private fun reject(block: () -> Unit) { try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) {} }

    @Test fun pathsAndDedicatedEnvelopesMatchBackend() {
        val visit = PatientV2Api::class.java.methods.single { it.name == "listVisits" }
        val task = PatientV2Api::class.java.methods.single { it.name == "listTasks" }
        assertEquals("api/v2/sessions/{sessionId}/visits", visit.getAnnotation(GET::class.java)!!.value)
        assertEquals("api/v2/visits/{visitId}/tasks", task.getAnnotation(GET::class.java)!!.value)
        assertTrue(visit.genericParameterTypes.last().typeName.contains("V2VisitPage"))
        assertTrue(task.genericParameterTypes.last().typeName.contains("V2TaskPage"))
    }

    @Test fun goldenExamplesPreserveEveryParentAndLargeStringField() {
        val v = validateVisitPage(visits(), context, V2PageRequest())
        val t = validateTaskPage(tasks(), context, v.items.single(), "SYNTHETIC-A", V2PageRequest())
        assertEquals(context.sessionId, v.sessionId)
        assertEquals(context.rulesetId, v.rulesetId)
        assertEquals(context.versionCode, v.versionCode)
        assertEquals(v.items.single().visitId, t.visitId)
        assertEquals("9999999999999999999", t.items.single().taskId)
        assertEquals("9999999999999999998", t.items.single().rowVersion)
        assertEquals("9999999999", t.items.single().occurrenceNo)
        assertTrue(t.items.single().required)
        assertNull(t.items.single().completedAt)
        assertNull(v.items.single().checkedInAt)
        assertEquals(1L, t.total)
        assertEquals(0, t.page)
        assertEquals(20, t.size)
    }

    @Test fun emptyBackendExamplesKeepMetadata() {
        val v = gson.fromJson(fixture("empty-visit-list"), V2VisitPage::class.java)
        val t = gson.fromJson(fixture("empty-task-list"), V2TaskPage::class.java)
        assertTrue(validateVisitPage(v, context, V2PageRequest()).items.isEmpty())
        assertTrue(validateTaskPage(t, context, visits().items.single(), "SYNTHETIC-A", V2PageRequest()).items.isEmpty())
        assertNull(nextPage(v.page, v.size, v.total))
    }

    @Test fun multipageReadsUseExplicitPagingAndRetainMetadata() = runBlocking {
        val original = visits()
        val seen = mutableListOf<V2PageRequest>()
        val reader = VisitTaskContractReader({ "Bearer fixture" }, { _, _, request ->
            seen += request
            Response.success(original.copy(items = listOf(original.items.single().copy(visitId = "${request.page + 1}")), total = 2, page = request.page, size = request.size))
        }, { _, _, _ -> Response.success(tasks()) })
        val first = reader.visits(context, V2PageRequest(0, 1))
        val second = reader.visits(context, nextPage(first.page, first.size, first.total)!!)
        assertEquals(listOf(V2PageRequest(0, 1), V2PageRequest(1, 1)), seen)
        assertEquals(2L, second.total)
        assertEquals(context.versionCode, second.versionCode)
        assertEquals(listOf("1", "2"), (first.items + second.items).map { it.visitId })
        assertNull(nextPage(second.page, second.size, second.total))
    }

    @Test fun pageBoundsAndOverflowNeverTruncate() {
        assertEquals(V2PageRequest(0, 20), V2PageRequest())
        V2PageRequest(Int.MAX_VALUE, 100)
        reject { V2PageRequest(-1, 20) }; reject { V2PageRequest(0, 0) }; reject { V2PageRequest(0, 101) }
        assertEquals(V2PageRequest(1, 20), nextPage(0, 20, 21))
        assertNull(nextPage(Int.MAX_VALUE, 100, 0))
        reject { nextPage(Int.MAX_VALUE, 100, Long.MAX_VALUE) }
        reject { validateVisitPage(visits().copy(total = 2), context, V2PageRequest()) }
        reject { validateVisitPage(visits().copy(page = 1), context, V2PageRequest()) }
    }

    @Test fun parentAndItemMismatchesAreRejectedIncludingEmptyPages() {
        val v = visits(); val t = tasks(); val selected = v.items.single()
        reject { validateVisitPage(v.copy(sessionId = "8"), context, V2PageRequest()) }
        reject { validateVisitPage(v.copy(rulesetId = "8"), context, V2PageRequest()) }
        reject { validateVisitPage(v.copy(versionCode = "other"), context, V2PageRequest()) }
        reject { validateVisitPage(v.copy(items = emptyList(), total = 0, sessionId = "8"), context, V2PageRequest()) }
        reject { validateVisitPage(v.copy(items = listOf(selected.copy(sessionId = "8"))), context, V2PageRequest()) }
        reject { validateTaskPage(t.copy(visitId = "8"), context, selected, "SYNTHETIC-A", V2PageRequest()) }
        reject { validateTaskPage(t.copy(sessionId = "8"), context, selected, "SYNTHETIC-A", V2PageRequest()) }
        reject { validateTaskPage(t.copy(rulesetId = "8"), context, selected, "SYNTHETIC-A", V2PageRequest()) }
        reject { validateTaskPage(t.copy(versionCode = "other"), context, selected, "SYNTHETIC-A", V2PageRequest()) }
        reject { validateTaskPage(t.copy(items = listOf(t.items.single().copy(visitId = "8"))), context, selected, "SYNTHETIC-A", V2PageRequest()) }
        reject { validateTaskPage(t, context, selected.copy(patientId = "OTHER"), "SYNTHETIC-A", V2PageRequest()) }
        reject { validateTaskPage(t, context, selected.copy(sessionId = "8"), "SYNTHETIC-A", V2PageRequest()) }
    }

    @Test fun malformedWireFieldsFailClosedInsteadOfGsonDefaults() {
        listOf("sessionId", "rulesetId", "versionCode", "total", "page", "size", "items").forEach { key ->
            val raw = JsonParser.parseString(fixture("visit-list")).asJsonObject
            raw.remove(key)
            reject { gson.fromJson(raw, V2VisitPage::class.java) }
        }
        listOf("required", "completedAt", "rowVersion").forEach { key ->
            val raw = JsonParser.parseString(fixture("task-list")).asJsonObject
            raw.getAsJsonArray("items")[0].asJsonObject.remove(key)
            reject { gson.fromJson(raw, V2TaskPage::class.java) }
        }
        val raw = JsonParser.parseString(fixture("task-list")).asJsonObject
        raw.getAsJsonArray("items")[0].asJsonObject.addProperty("required", "true")
        reject { gson.fromJson(raw, V2TaskPage::class.java) }
        raw.getAsJsonArray("items")[0].asJsonObject.addProperty("required", false)
        assertFalse(gson.fromJson(raw, V2TaskPage::class.java).items.single().required)
        raw.getAsJsonArray("items")[0].asJsonObject.addProperty("taskId", 42)
        reject { gson.fromJson(raw, V2TaskPage::class.java) }
    }

    @Test fun isolatedReaderMapsErrorsAndRequiresTrustedSelectionBeforeTransport() = runBlocking {
        var calls = 0
        var status = 401
        val reader = VisitTaskContractReader({ "Bearer fixture" }, { _, _, _ ->
            calls++
            Response.error<V2VisitPage>(status, "{}".toResponseBody("application/json".toMediaType()))
        }, { _, _, _ -> calls++; Response.success(tasks()) })
        listOf(401,403,404,409).forEach { value ->
            status = value
            try { reader.visits(context); fail("expected HTTP error") } catch (e: V2Error) {
                assertEquals(V2Error.fromStatus(value)::class, e::class)
            }
        }
        assertEquals(4, calls)
        try { reader.tasks(context, visits().items.single().copy(patientId = "OTHER"), "SYNTHETIC-A"); fail("expected selection rejection") } catch (_: IllegalArgumentException) {}
        assertEquals(4, calls)
        val noAuth = VisitTaskContractReader(NoTrustedV2Auth, { _, _, _ -> calls++; Response.success(visits()) }, { _, _, _ -> calls++; Response.success(tasks()) })
        try { noAuth.visits(context); fail("expected auth error") } catch (_: V2Error.AuthUnavailable) {}
        try { noAuth.tasks(context, visits().items.single(), "SYNTHETIC-A"); fail("expected auth error") } catch (_: V2Error.AuthUnavailable) {}
        assertEquals(4, calls)
    }

    @Test fun numericIdsRejectZeroAndMoreThanNineteenDigits() {
        listOf("0", "10000000000000000000").forEach { invalid ->
            listOf("sessionId", "rulesetId").forEach { field ->
                val raw = JsonParser.parseString(fixture("visit-list")).asJsonObject
                raw.addProperty(field, invalid)
                reject { gson.fromJson(raw, V2VisitPage::class.java) }
            }
            listOf("visitId", "taskId", "examDefId").forEach { field ->
                val raw = JsonParser.parseString(fixture("task-list")).asJsonObject
                raw.getAsJsonArray("items")[0].asJsonObject.addProperty(field, invalid)
                reject { gson.fromJson(raw, V2TaskPage::class.java) }
            }
        }
    }
}
