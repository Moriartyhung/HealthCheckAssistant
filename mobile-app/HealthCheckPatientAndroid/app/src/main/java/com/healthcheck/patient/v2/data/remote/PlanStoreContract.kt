package com.healthcheck.patient.v2.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.V2TaskExecutions

internal val PLAN_STORE_ID = Regex("[1-9][0-9]{0,18}")
private val CODE = Regex("[A-Z][A-Z0-9_]{0,31}")

/** Gson 會把數字 ID 轉成字串、缺少的欄位留成 null；在建立 DTO 之前先嚴格檢查 P4 的線上格式（fail closed）。 */
internal object PlanStoreWire {
    fun taskExecutions(json: JsonElement) {
        val o = obj(json)
        id(o, "taskId"); id(o, "sessionId"); revision(o, "revision"); code(o, "status")
        list(o, "executions").forEach(::execution)
    }

    private fun execution(json: JsonElement) {
        val o = obj(json)
        id(o, "taskId"); code(o, "status"); nullableText(o, "planVersion")
        val slot = o.get("plannedSlot")
        if (slot != null && !slot.isJsonNull) {
            val s = obj(slot)
            id(s, "taskId"); id(s, "offeringId")
            require(int(s, "endSec") >= int(s, "startSec")) { "Slot ends before it starts" }
        }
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

/** 回應必須屬於要求的檢查項目；否則視為格式錯誤，不採用。 */
internal fun V2TaskExecutions.requireTask(taskId: String): V2TaskExecutions =
    also { if (this.taskId != taskId || executions.any { it.taskId != taskId }) throw V2Error.InvalidResponse() }
