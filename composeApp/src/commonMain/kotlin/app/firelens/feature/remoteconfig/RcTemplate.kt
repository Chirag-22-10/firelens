package app.firelens.feature.remoteconfig

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

enum class RcValueType { STRING, BOOLEAN, NUMBER, JSON, PARAMETER_VALUE_TYPE_UNSPECIFIED;

    val label: String get() = if (this == PARAMETER_VALUE_TYPE_UNSPECIFIED) "Unspecified" else name.lowercase().replaceFirstChar { it.uppercase() }

    companion object {
        fun parse(value: String?): RcValueType = entries.firstOrNull { it.name == value } ?: PARAMETER_VALUE_TYPE_UNSPECIFIED
    }
}

/** A parameter value. Personalization, rollout and experiment values are preserved verbatim but not editable here. */
sealed interface RcValue {
    data class Explicit(val value: String) : RcValue
    data object InAppDefault : RcValue
    data class Special(val kind: String, val raw: JsonObject) : RcValue

    fun toJson(): JsonObject = when (this) {
        is Explicit -> JsonObject(mapOf("value" to JsonPrimitive(value)))
        InAppDefault -> JsonObject(mapOf("useInAppDefault" to JsonPrimitive(true)))
        is Special -> raw
    }

    val display: String
        get() = when (this) {
            is Explicit -> value
            InAppDefault -> "(use in-app default)"
            is Special -> "($kind)"
        }

    companion object {
        fun from(element: JsonElement?): RcValue? {
            val obj = element as? JsonObject ?: return null
            obj["value"]?.let { v -> (v as? JsonPrimitive)?.contentOrNull?.let { return Explicit(it) } }
            if ((obj["useInAppDefault"] as? JsonPrimitive)?.booleanOrNull == true) return InAppDefault
            val kind = obj.keys.firstOrNull() ?: return null
            return Special(kind.removeSuffix("Value"), obj)
        }
    }
}

data class RcParameter(
    val key: String,
    val group: String?,
    val valueType: RcValueType,
    val description: String?,
    val defaultValue: RcValue?,
    val conditionalValues: List<Pair<String, RcValue>>,
    val raw: JsonObject,
)

data class RcCondition(val name: String, val expression: String, val tagColor: String?)

data class RcGroup(val name: String, val description: String?, val parameterKeys: List<String>)

data class RcVersionInfo(
    val versionNumber: String,
    val updateTime: String?,
    val updateUserEmail: String?,
    val updateOrigin: String?,
    val updateType: String?,
    val description: String?,
    val rollbackSource: String?,
) {
    companion object {
        fun from(obj: JsonObject?): RcVersionInfo? {
            obj ?: return null
            fun s(k: String) = (obj[k] as? JsonPrimitive)?.contentOrNull
            return RcVersionInfo(
                versionNumber = s("versionNumber") ?: return null,
                updateTime = s("updateTime"),
                updateUserEmail = ((obj["updateUser"] as? JsonObject)?.get("email") as? JsonPrimitive)?.contentOrNull,
                updateOrigin = s("updateOrigin"),
                updateType = s("updateType"),
                description = s("description"),
                rollbackSource = s("rollbackSource"),
            )
        }
    }
}

/** User-entered changes for one parameter. */
data class RcParameterEdit(
    val key: String,
    val group: String?,
    val valueType: RcValueType,
    val description: String?,
    val defaultValue: RcValue?,
    val conditionalValues: List<Pair<String, RcValue>>,
)

/**
 * An immutable Remote Config template backed by the raw JSON returned by the REST API.
 * Every edit copies the JSON and touches only the affected parameter, so conditions, groups
 * and fields this app does not understand survive a publish unchanged.
 */
class RcTemplate(val json: JsonObject) {

    val conditions: List<RcCondition> by lazy {
        (json["conditions"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            RcCondition(
                name = o.str("name") ?: return@mapNotNull null,
                expression = o.str("expression").orEmpty(),
                tagColor = o.str("tagColor"),
            )
        }
    }

    val groups: List<RcGroup> by lazy {
        groupsObject().map { (name, el) ->
            val o = el as? JsonObject ?: JsonObject(emptyMap())
            RcGroup(name, o.str("description"), (o["parameters"] as? JsonObject)?.keys?.toList().orEmpty())
        }
    }

    val parameters: List<RcParameter> by lazy {
        val top = parametersObject(json).map { (k, v) -> parseParameter(k, null, v) }
        val grouped = groupsObject().flatMap { (g, el) ->
            parametersObject(el as? JsonObject).map { (k, v) -> parseParameter(k, g, v) }
        }
        (top + grouped).sortedBy { it.key.lowercase() }
    }

    val version: RcVersionInfo? by lazy { RcVersionInfo.from(json["version"] as? JsonObject) }

    fun parameter(key: String): RcParameter? = parameters.firstOrNull { it.key == key }

    /** Adds or replaces a parameter. [originalKey] is the key being edited (null for a new parameter). */
    fun withParameter(edit: RcParameterEdit, originalKey: String?): RcTemplate {
        val existing = originalKey?.let { parameter(it) }
        val base = existing?.raw ?: JsonObject(emptyMap())
        val paramJson = buildMap<String, JsonElement> {
            putAll(base)
            remove("defaultValue")
            remove("conditionalValues")
            remove("description")
            remove("valueType")
            edit.defaultValue?.let { put("defaultValue", it.toJson()) }
            if (edit.conditionalValues.isNotEmpty()) {
                put("conditionalValues", JsonObject(edit.conditionalValues.associate { (c, v) -> c to v.toJson() }))
            }
            edit.description?.takeIf { it.isNotBlank() }?.let { put("description", JsonPrimitive(it)) }
            put("valueType", JsonPrimitive(edit.valueType.name))
        }
        val removed = if (originalKey != null) withoutParameter(originalKey).json else json
        return RcTemplate(insertParameter(removed, edit.key, edit.group?.takeIf { it.isNotBlank() }, JsonObject(paramJson)))
    }

    fun withoutParameter(key: String): RcTemplate {
        val map = json.toMutableMap()
        parametersObject(json).takeIf { key in it }?.let { params ->
            map["parameters"] = JsonObject(params - key)
        }
        val groups = groupsObject()
        if (groups.isNotEmpty()) {
            map["parameterGroups"] = JsonObject(
                groups.mapValues { (_, g) ->
                    val go = g as? JsonObject ?: return@mapValues g
                    val gp = parametersObject(go)
                    if (key in gp) JsonObject(go + ("parameters" to JsonObject(gp - key))) else go
                },
            )
        }
        return RcTemplate(JsonObject(map))
    }

    /** The PUT body: the full template without the output-only version metadata (except a description). */
    fun publishBody(description: String?): JsonObject {
        val map = json.toMutableMap()
        map.remove("version")
        description?.takeIf { it.isNotBlank() }?.let { map["version"] = JsonObject(mapOf("description" to JsonPrimitive(it))) }
        return JsonObject(map)
    }

    /** Template content without version metadata, for equality checks. */
    fun content(): JsonObject = JsonObject(json - "version")

    private fun groupsObject(): Map<String, JsonElement> = (json["parameterGroups"] as? JsonObject).orEmpty()

    private fun insertParameter(root: JsonObject, key: String, group: String?, param: JsonObject): JsonObject {
        val map = root.toMutableMap()
        if (group == null) {
            map["parameters"] = JsonObject(parametersObject(root) + (key to param))
        } else {
            val groups = (root["parameterGroups"] as? JsonObject).orEmpty().toMutableMap()
            val g = (groups[group] as? JsonObject) ?: JsonObject(emptyMap())
            groups[group] = JsonObject(g + ("parameters" to JsonObject(parametersObject(g) + (key to param))))
            map["parameterGroups"] = JsonObject(groups)
        }
        return JsonObject(map)
    }

    private fun parseParameter(key: String, group: String?, el: JsonElement): RcParameter {
        val o = el as? JsonObject ?: JsonObject(emptyMap())
        val conditional = (o["conditionalValues"] as? JsonObject).orEmpty().mapNotNull { (c, v) -> RcValue.from(v)?.let { c to it } }
        return RcParameter(
            key = key,
            group = group,
            valueType = RcValueType.parse(o.str("valueType")),
            description = o.str("description"),
            defaultValue = RcValue.from(o["defaultValue"]),
            conditionalValues = conditional,
            raw = o,
        )
    }

    companion object {
        fun empty() = RcTemplate(JsonObject(emptyMap()))

        private fun parametersObject(o: JsonObject?): Map<String, JsonElement> = (o?.get("parameters") as? JsonObject).orEmpty()
        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    }

    override fun equals(other: Any?) = other is RcTemplate && other.json == json
    override fun hashCode() = json.hashCode()
}

private fun JsonPrimitive.safeContent(): String? = runCatching { jsonPrimitive.contentOrNull }.getOrNull()
