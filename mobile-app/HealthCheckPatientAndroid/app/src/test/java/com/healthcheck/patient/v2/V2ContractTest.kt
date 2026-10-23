package com.healthcheck.patient.v2

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.healthcheck.patient.v2.data.ExecutionStatus
import com.healthcheck.patient.v2.data.SessionStatus
import com.healthcheck.patient.v2.data.TaskStatus
import com.healthcheck.patient.v2.data.V2Enums
import com.healthcheck.patient.v2.data.V2Execution
import com.healthcheck.patient.v2.data.V2Task
import com.healthcheck.patient.v2.data.V2Visit
import com.healthcheck.patient.v2.data.VisitStatus
import java.io.File
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Web／Android DTO 一致性測試：比對 docs/v2/contracts/v2-enums.json（React 測試比對同一份）
 * 與後端組員提供的合成範例 docs/v2/phase-02f/examples 目錄下的 JSON。
 */
class V2ContractTest {
    private fun repoFile(path: String) = File("../../../$path").also { assertTrue("missing ${it.absolutePath}", it.isFile) }
    private val contract: JsonObject = JsonParser.parseString(repoFile("docs/v2/contracts/v2-enums.json").readText()).asJsonObject
    private fun list(group: String, key: String) = contract.getAsJsonObject(group).getAsJsonArray(key).map { it.asString }
    private fun fieldsOf(type: Class<*>) = type.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }.map { it.name }.toSet()

    @Test fun enumsMatchTheSharedContract() {
        assertEquals(list("enums", "sessionStatus"), SessionStatus.ALL)
        assertEquals(list("enums", "visitStatus"), VisitStatus.ALL)
        assertEquals(list("enums", "taskStatus"), TaskStatus.ALL)
        assertEquals(list("enums", "executionStatus"), ExecutionStatus.ALL)
        assertEquals(list("enums", "rulesetStatus"), V2Enums.RULESET_STATUS)
        assertEquals(list("enums", "flowMode"), V2Enums.FLOW_MODE)
        assertEquals(list("enums", "variantCode"), V2Enums.VARIANT_CODE)
        assertEquals(list("enums", "sourceKind"), V2Enums.SOURCE_KIND)
        assertEquals(list("enums", "flowRole"), V2Enums.FLOW_ROLE)
        assertEquals(list("enums", "examKind"), V2Enums.EXAM_KIND)
        assertEquals(list("enums", "fastingMode"), V2Enums.FASTING_MODE)
    }

    @Test fun draftFieldNamesMatchTheSharedContract() {
        assertEquals(list("fields", "visit").toSet(), fieldsOf(V2Visit::class.java))
        assertEquals(list("fields", "task").toSet(), fieldsOf(V2Task::class.java))
        assertEquals(list("fields", "execution").toSet(), fieldsOf(V2Execution::class.java))
    }

    @Test fun backendSyntheticExamplesParseWithStringIdsAndNoPatientName() {
        val gson = Gson()
        val visit = gson.fromJson(repoFile("docs/v2/phase-02f/examples/visit-draft.json").readText(), V2Visit::class.java)
        val task = gson.fromJson(repoFile("docs/v2/phase-02f/examples/task-draft.json").readText(), V2Task::class.java)
        val execution = gson.fromJson(repoFile("docs/v2/phase-02f/examples/execution-draft.json").readText(), V2Execution::class.java)
        val decimal = Regex("0|[1-9][0-9]{0,18}")
        listOf(visit.visitId, visit.sessionId, visit.occurrenceNo, visit.rowVersion, task.taskId, task.occurrenceNo, execution.executionId, execution.attemptNo)
            .forEach { assertTrue("not a decimal string: $it", decimal.matches(it)) }
        assertTrue(visit.status in VisitStatus.ALL)
        assertTrue(task.status in TaskStatus.ALL)
        assertTrue(execution.status in ExecutionStatus.ALL)
        assertEquals(true, task.required)
        assertEquals(null, visit.checkedInAt)
        assertTrue("patientName" !in fieldsOf(V2Visit::class.java))
    }
}
