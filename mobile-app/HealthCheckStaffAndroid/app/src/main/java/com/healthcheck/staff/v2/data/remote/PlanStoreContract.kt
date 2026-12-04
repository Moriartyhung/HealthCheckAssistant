package com.healthcheck.staff.v2.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2PlanState
import com.healthcheck.staff.v2.data.V2TaskCommandResult
import com.healthcheck.staff.v2.data.V2TaskExecutions

/** P2／P3 的 CSRF token 回應（GET api/v2/plan-store/csrf）。 */
data class V2CsrfToken(val headerName: String, val token: String)

internal val PLAN_STORE_ID = Regex("[1-9][0-9]{0,18}")
internal val PLAN_STORE_KEY = Regex("[A-Za-z0-9._:-]{1,64}")
internal val PLAN_STORE_VERSION = Regex("[A-Za-z0-9._:-]{1,80}")
private val CODE = Regex("[A-Z][A-Z0-9_]{0,31}")

/**
 * Gson 會把數字 ID 轉成字串、缺少的欄位留成 null；在建立 DTO 之前先嚴格檢查線上格式（fail closed）。
 * 由 [v2ContractGson] 註冊。
 */
internal object PlanStoreWire {
    fun planState(json: JsonElement) {
        val o = obj(json)
        id(o, "sessionId"); revision(o, "revision"); nullableText(o, "epochAt"); int(o, "planBasis"); bool(o, "replanPending")
        val active = o.get("active")
        if (active != null && !active.isJsonNull) plan(obj(active))
        list(o, "completed").forEach(::execution)
        list(o, "inProgress").forEach(::execution)
    }

    fun taskExecutions(json: JsonElement) {
        val o = obj(json)
        id(o, "taskId"); id(o, "sessionId"); revision(o, "revision"); code(o, "status")
        list(o, "executions").forEach(::execution)
    }

    fun command(json: JsonElement) {
        val o = obj(json)
        id(o, "sessionId"); id(o, "taskId"); revision(o, "revision"); int(o, "actualSec")
        require(text(o, "outcome") in setOf("APPLIED", "REPLAYED")) { "Invalid outcome" }
    }

    /** V2.1 M1：P5 只接受合成、未發布、Java 驗算通過、時段不重複的候選。 */
    fun replan(json: JsonElement) {
        val o = obj(json)
        require(text(o, "dataClass") == "SYNTHETIC" && text(o, "publicationStatus") == "NOT_PUBLISHED") { "Not synthetic" }
        id(o, "sessionId"); revision(o, "baseRevision")
        require(text(o, "outcome") == "CANDIDATE_READY" && text(o, "javaValidation") == "PASSED") { "Not a verified candidate" }
        require(PLAN_STORE_VERSION.matches(text(o, "candidateVersion"))) { "Invalid candidate version" }
        val base = o.get("baseVersion")
        if (base != null && !base.isJsonNull) require(PLAN_STORE_VERSION.matches(text(o, "baseVersion"))) { "Invalid base version" }
        nullableText(o, "solverStatus")
        val slots = list(o, "slots").map { obj(it) }
        slots.forEach(::slot)
        require(slots.map { text(it, "taskId") }.toSet().size == slots.size) { "Duplicate slot" }
    }

    /** V2.1 M1：P6 的回應。 */
    fun activation(json: JsonElement) {
        val o = obj(json)
        require(text(o, "dataClass") == "SYNTHETIC" && text(o, "outcome") == "ACTIVATED") { "Not activated" }
        id(o, "sessionId"); revision(o, "revision")
        require(PLAN_STORE_VERSION.matches(text(o, "version"))) { "Invalid version" }
        nullableText(o, "parentVersion")
    }

    fun csrf(json: JsonElement) {
        val o = obj(json)
        require(text(o, "headerName") == "X-HC-V2-CSRF") { "Unexpected CSRF header" }
        require(text(o, "token").isNotBlank()) { "Blank CSRF token" }
    }

    private fun plan(o: JsonObject) {
        require(PLAN_STORE_VERSION.matches(text(o, "version"))) { "Invalid plan version" }
        listOf("parentVersion", "runId", "solverStatus", "javaValidation").forEach { nullableText(o, it) }
        list(o, "slots").forEach { slot(obj(it)) }
    }

    private fun slot(o: JsonObject) {
        id(o, "taskId"); id(o, "offeringId")
        require(int(o, "endSec") >= int(o, "startSec")) { "Slot ends before it starts" }
    }

    private fun execution(json: JsonElement) {
        val o = obj(json)
        id(o, "taskId"); code(o, "status"); nullableText(o, "planVersion")
        val slot = o.get("plannedSlot")
        if (slot != null && !slot.isJsonNull) slot(obj(slot))
        val started = int(o, "startedSec")
        val completed = o.get("completedSec")
        if (completed != null && !completed.isJsonNull) require(intValue(completed) >= started) { "Completed before started" }
    }

    private fun obj(json: JsonElement): JsonObject { require(json.isJsonObject) { "Expected object" }; return json.asJsonObject }
    private fun field(o: JsonObject, name: String): JsonElement = o.get(name) ?: throw IllegalArgumentException("Missing $name")
    private fun text(o: JsonObject, name: String): String {
        val v = field(o, name)
        require(v.isJsonPrimitive && v.asJsonPrimitive.isString) { "Expected string $name" }
        return v.asString
    }
    private fun nullableText(o: JsonObject, name: String) {
        val v = o.get(name)
        if (v == null || v.isJsonNull) return
        require(v.isJsonPrimitive && v.asJsonPrimitive.isString && v.asString.length <= 128) { "Expected string $name" }
    }
    private fun id(o: JsonObject, name: String) = require(PLAN_STORE_ID.matches(text(o, name))) { "Invalid id $name" }
    private fun code(o: JsonObject, name: String) = require(CODE.matches(text(o, name))) { "Invalid code $name" }
    private fun bool(o: JsonObject, name: String) {
        val v = field(o, name)
        require(v.isJsonPrimitive && v.asJsonPrimitive.isBoolean) { "Expected boolean $name" }
    }
    private fun list(o: JsonObject, name: String): List<JsonElement> {
        val v = field(o, name)
        require(v.isJsonArray) { "Expected array $name" }
        return v.asJsonArray.toList()
    }
    private fun revision(o: JsonObject, name: String) {
        val v = field(o, name)
        require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber && v.asString.matches(Regex("0|[1-9][0-9]{0,17}"))) { "Invalid revision" }
    }
    private fun int(o: JsonObject, name: String): Int = intValue(field(o, name))
    private fun intValue(v: JsonElement): Int {
        require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber && v.asString.matches(Regex("0|[1-9][0-9]{0,9}"))) { "Invalid seconds" }
        val value = v.asString.toLong()
        require(value <= Int.MAX_VALUE) { "Seconds out of range" }
        return value.toInt()
    }
}

/** 回應必須屬於要求的場次／檢查項目；否則視為格式錯誤，不採用。 */
internal fun V2PlanState.requireSession(sessionId: String): V2PlanState =
    also { if (this.sessionId != sessionId) throw V2Error.InvalidResponse() }

internal fun V2TaskExecutions.requireTask(taskId: String): V2TaskExecutions =
    also { if (this.taskId != taskId || executions.any { it.taskId != taskId }) throw V2Error.InvalidResponse() }

internal fun V2TaskCommandResult.requireTarget(sessionId: String, taskId: String): V2TaskCommandResult =
    also { if (this.sessionId != sessionId || this.taskId != taskId) throw V2Error.InvalidResponse() }

/** 從 CSRF 回應的 Set-Cookie 取出 Plan-Store 的 CSRF cookie，命令時以 Cookie 標頭送回（App 沒有 CookieJar）。 */
internal fun planStoreCsrfCookie(setCookies: List<String>): String? = setCookies.asSequence()
    .map { it.substringBefore(';').trim() }
    .firstOrNull { it.startsWith("HC_V2_PLANSTORE_CSRF=") && it.length > "HC_V2_PLANSTORE_CSRF=".length }

internal fun com.healthcheck.staff.v2.data.V2ReplanCandidate.requireSession(sessionId: String) =
    also { if (this.sessionId != sessionId) throw V2Error.InvalidResponse() }

internal fun com.healthcheck.staff.v2.data.V2PlanActivation.requireTarget(sessionId: String, version: String) =
    also { if (this.sessionId != sessionId || this.version != version) throw V2Error.InvalidResponse() }
