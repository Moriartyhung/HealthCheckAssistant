package com.healthcheck.staff.v2.data.remote

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.healthcheck.staff.v2.data.*
import retrofit2.Response

/** Backend read envelopes: parent context is retained even for an empty page. */
data class V2VisitPage(val sessionId: String, val rulesetId: String, val versionCode: String,
    val items: List<V2Visit>, val total: Long, val page: Int, val size: Int)
data class V2TaskPage(val visitId: String, val sessionId: String, val rulesetId: String, val versionCode: String,
    val items: List<V2Task>, val total: Long, val page: Int, val size: Int)

internal data class V2ReadContext(val sessionId: String, val rulesetId: String, val versionCode: String)
internal data class V2PageRequest(val page: Int = 0, val size: Int = 20) {
    init { require(page >= 0 && size in 1..100) { "Invalid V2 paging" } }
}

/** Explicit page navigation, not an all-pages snapshot or an implicit first-page list. */
internal fun nextPage(page: Int, size: Int, total: Long): V2PageRequest? {
    V2PageRequest(page, size)
    require(total >= 0)
    if ((page.toLong() + 1) * size >= total) return null
    require(page < Int.MAX_VALUE) { "V2 page range exhausted" }
    return V2PageRequest(page + 1, size)
}

private fun validatePage(total: Long, page: Int, size: Int, count: Int, request: V2PageRequest) {
    require(page == request.page && size == request.size && total >= 0) { "V2 page metadata mismatch" }
    val remaining = (total - page.toLong() * size).coerceAtLeast(0)
    require(count.toLong() == minOf(size.toLong(), remaining)) { "Incomplete V2 page" }
}
private fun parent(sessionId: String, rulesetId: String, versionCode: String, expected: V2ReadContext) {
    require(sessionId == expected.sessionId && rulesetId == expected.rulesetId && versionCode == expected.versionCode) { "V2 parent mismatch" }
}
private fun selected(context: V2ReadContext, visit: V2Visit, patientId: String) {
    require(patientId.isNotBlank() && visit.patientId == patientId && visit.sessionId == context.sessionId && visit.rulesetId == context.rulesetId) { "V2 selected visit mismatch" }
}
internal fun validateVisitPage(value: V2VisitPage, expected: V2ReadContext, request: V2PageRequest): V2VisitPage {
    parent(value.sessionId, value.rulesetId, value.versionCode, expected)
    validatePage(value.total, value.page, value.size, value.items.size, request)
    require(value.items.map { it.visitId }.distinct().size == value.items.size) { "Duplicate V2 visit" }
    value.items.forEach { require(it.sessionId == expected.sessionId && it.rulesetId == expected.rulesetId) { "V2 visit parent mismatch" } }
    return value
}
internal fun validateTaskPage(value: V2TaskPage, expected: V2ReadContext, trustedVisit: V2Visit, expectedPatientId: String, request: V2PageRequest): V2TaskPage {
    selected(expected, trustedVisit, expectedPatientId)
    parent(value.sessionId, value.rulesetId, value.versionCode, expected)
    require(value.visitId == trustedVisit.visitId) { "V2 task visit mismatch" }
    validatePage(value.total, value.page, value.size, value.items.size, request)
    require(value.items.map { it.taskId }.distinct().size == value.items.size) { "Duplicate V2 task" }
    value.items.forEach { require(it.visitId == trustedVisit.visitId && it.sessionId == expected.sessionId && it.rulesetId == expected.rulesetId) { "V2 task parent mismatch" } }
    return value
}

/** Isolated contract seam for offline/test-injected transports. Production repositories remain blocked.
 * Each call returns one validated page with its original metadata; callers must explicitly request
 * subsequent pages. Different requests are separate server snapshots, not one atomic collection.
 * The selected Visit must come from trusted application context; Task has no patientId to infer.
 */
internal class VisitTaskContractReader(
    private val auth: V2AuthProvider,
    private val visitTransport: suspend (String, String, V2PageRequest) -> Response<V2VisitPage>,
    private val taskTransport: suspend (String, String, V2PageRequest) -> Response<V2TaskPage>,
) {
    suspend fun visits(context: V2ReadContext, request: V2PageRequest = V2PageRequest()): V2VisitPage {
        val header = auth.authorizationHeader() ?: throw V2Error.AuthUnavailable()
        return validateVisitPage(v2Call { visitTransport(header, context.sessionId, request) }, context, request)
    }
    suspend fun tasks(context: V2ReadContext, trustedVisit: V2Visit, expectedPatientId: String, request: V2PageRequest = V2PageRequest()): V2TaskPage {
        val header = auth.authorizationHeader() ?: throw V2Error.AuthUnavailable()
        selected(context, trustedVisit, expectedPatientId)
        return validateTaskPage(v2Call { taskTransport(header, trustedVisit.visitId, request) }, context, trustedVisit, expectedPatientId, request)
    }
}

/** Gson normally coerces numeric IDs to strings and missing Boolean to false. Fail closed for
 * the new read envelopes before constructing DTOs. This does not change Debug Demo models.
 */
internal fun v2ContractGson(): Gson {
    val plain = Gson()
    return GsonBuilder()
        .registerTypeAdapter(V2VisitPage::class.java, JsonDeserializer<V2VisitPage> { json, _, _ ->
            wirePage(json, false); plain.fromJson(json, V2VisitPage::class.java)
        })
        .registerTypeAdapter(V2TaskPage::class.java, JsonDeserializer<V2TaskPage> { json, _, _ ->
            wirePage(json, true); plain.fromJson(json, V2TaskPage::class.java)
        })
        .registerTypeAdapter(com.healthcheck.staff.v2.data.V2PlanState::class.java, JsonDeserializer { json, _, _ ->
            PlanStoreWire.planState(json); plain.fromJson(json, com.healthcheck.staff.v2.data.V2PlanState::class.java)
        })
        .registerTypeAdapter(com.healthcheck.staff.v2.data.V2TaskExecutions::class.java, JsonDeserializer { json, _, _ ->
            PlanStoreWire.taskExecutions(json); plain.fromJson(json, com.healthcheck.staff.v2.data.V2TaskExecutions::class.java)
        })
        .registerTypeAdapter(com.healthcheck.staff.v2.data.V2TaskCommandResult::class.java, JsonDeserializer { json, _, _ ->
            PlanStoreWire.command(json); plain.fromJson(json, com.healthcheck.staff.v2.data.V2TaskCommandResult::class.java)
        })
        .registerTypeAdapter(com.healthcheck.staff.v2.data.V2ReplanCandidate::class.java, JsonDeserializer { json, _, _ ->
            PlanStoreWire.replan(json); plain.fromJson(json, com.healthcheck.staff.v2.data.V2ReplanCandidate::class.java)
        })
        .registerTypeAdapter(com.healthcheck.staff.v2.data.V2PlanActivation::class.java, JsonDeserializer { json, _, _ ->
            PlanStoreWire.activation(json); plain.fromJson(json, com.healthcheck.staff.v2.data.V2PlanActivation::class.java)
        })
        .registerTypeAdapter(V2CsrfToken::class.java, JsonDeserializer { json, _, _ ->
            PlanStoreWire.csrf(json); plain.fromJson(json, V2CsrfToken::class.java)
        }).create()
}
private fun JsonObject.field(name: String): JsonElement = get(name) ?: throw IllegalArgumentException("Missing V2 field")
private fun JsonObject.text(name: String, nullable: Boolean = false) {
    val value = field(name)
    require((nullable && value.isJsonNull) || (value.isJsonPrimitive && value.asJsonPrimitive.isString && (nullable || value.asString.isNotBlank()))) { "Invalid V2 string" }
}
private fun JsonObject.decimal(name: String) {
    text(name)
    require(field(name).asString.matches(Regex("0|[1-9][0-9]*"))) { "Invalid V2 decimal string" }
}
private fun JsonObject.positiveId(name: String) {
    text(name)
    require(field(name).asString.matches(Regex("[1-9][0-9]{0,18}"))) { "Invalid V2 identifier" }
}
private fun wirePage(json: JsonElement, task: Boolean) {
    require(json.isJsonObject) { "Invalid V2 envelope" }
    val page = json.asJsonObject
    page.positiveId("sessionId"); page.positiveId("rulesetId"); page.text("versionCode")
    if (task) page.positiveId("visitId")
    listOf("total", "page", "size").forEach {
        val value = page.field(it)
        require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber && value.asString.matches(Regex("0|[1-9][0-9]*"))) { "Invalid V2 paging number" }
    }
    val total = page.field("total").asString.toLongOrNull() ?: throw IllegalArgumentException("Invalid V2 total")
    val number = page.field("page").asString.toIntOrNull() ?: throw IllegalArgumentException("Invalid V2 page")
    val size = page.field("size").asString.toIntOrNull() ?: throw IllegalArgumentException("Invalid V2 size")
    val request = V2PageRequest(number, size)
    val items = page.field("items")
    require(items.isJsonArray) { "Invalid V2 items" }
    validatePage(total, number, size, items.asJsonArray.size(), request)
    items.asJsonArray.forEach { element ->
        require(element.isJsonObject) { "Invalid V2 item" }
        val item = element.asJsonObject
        listOf("visitId", "sessionId", "rulesetId").forEach { item.positiveId(it) }
        listOf("occurrenceNo", "rowVersion").forEach { item.decimal(it) }
        if (task) {
            listOf("taskId", "examDefId").forEach { item.positiveId(it) }
            listOf("examCode", "examName", "variantCode", "status", "sourceKind").forEach { item.text(it) }
            listOf("earliestStartAt", "latestEndAt", "completedAt").forEach { item.text(it, true) }
            val required = item.field("required")
            require(required.isJsonPrimitive && required.asJsonPrimitive.isBoolean) { "Invalid V2 required flag" }
        } else {
            listOf("patientId", "flowMode", "status").forEach { item.text(it) }
            listOf("arrivalSeq", "checkedInAt", "releaseAt", "dueAt", "mobilityProfile").forEach { item.text(it, true) }
        }
    }
}
