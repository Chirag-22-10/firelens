package app.firelens.remoteconfig

import app.firelens.feature.remoteconfig.ChangeType
import app.firelens.feature.remoteconfig.RcParameterEdit
import app.firelens.feature.remoteconfig.RcTemplate
import app.firelens.feature.remoteconfig.RcValue
import app.firelens.feature.remoteconfig.RcValueType
import app.firelens.feature.remoteconfig.TemplateDiffer
import app.firelens.feature.remoteconfig.TemplateValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fixture shaped like a real Remote Config REST template, including fields FireLens does not model. */
private val TEMPLATE = """
{
  "conditions": [
    {"name": "ios_users", "expression": "device.os == 'ios'", "tagColor": "BLUE"},
    {"name": "beta", "expression": "app.userProperty['beta'] == 'true'"}
  ],
  "parameters": {
    "welcome_message": {
      "defaultValue": {"value": "Hello"},
      "conditionalValues": {"ios_users": {"value": "Hello iOS"}},
      "valueType": "STRING",
      "description": "Shown on launch"
    },
    "rollout_flag": {
      "defaultValue": {"rolloutValue": {"rolloutId": "rollout_1", "value": "true", "percent": 10}},
      "valueType": "BOOLEAN"
    },
    "use_default": {"defaultValue": {"useInAppDefault": true}, "valueType": "NUMBER"}
  },
  "parameterGroups": {
    "checkout": {
      "description": "Checkout flow",
      "parameters": {
        "max_items": {"defaultValue": {"value": "10"}, "valueType": "NUMBER", "futureField": {"x": 1}}
      }
    }
  },
  "futureTopLevel": {"keep": "me"},
  "version": {"versionNumber": "42", "updateUser": {"email": "dev@example.com"}, "updateOrigin": "CONSOLE"}
}
""".trimIndent()

private fun template() = RcTemplate(Json.parseToJsonElement(TEMPLATE).jsonObject)

private fun edit(
    key: String,
    value: String,
    type: RcValueType = RcValueType.STRING,
    group: String? = null,
    conditional: List<Pair<String, RcValue>> = emptyList(),
) = RcParameterEdit(key, group, type, null, RcValue.Explicit(value), conditional)

class RemoteConfigTemplateTest {
    @Test
    fun parsesParametersConditionsGroupsAndVersion() {
        val t = template()
        assertEquals(listOf("max_items", "rollout_flag", "use_default", "welcome_message"), t.parameters.map { it.key })
        assertEquals("checkout", t.parameter("max_items")?.group)
        assertEquals(listOf("ios_users", "beta"), t.conditions.map { it.name })
        assertEquals("42", t.version?.versionNumber)

        val welcome = assertNotNull(t.parameter("welcome_message"))
        assertEquals(RcValue.Explicit("Hello"), welcome.defaultValue)
        assertEquals(listOf("ios_users" to RcValue.Explicit("Hello iOS")), welcome.conditionalValues)
        assertEquals(RcValue.InAppDefault, t.parameter("use_default")?.defaultValue)
        assertIs<RcValue.Special>(t.parameter("rollout_flag")?.defaultValue)
    }

    @Test
    fun editingOneParameterPreservesEverythingElse() {
        val before = template()
        val after = before.withParameter(edit("welcome_message", "Hi"), originalKey = "welcome_message")

        assertEquals(RcValue.Explicit("Hi"), after.parameter("welcome_message")?.defaultValue)
        // Untouched content survives byte-for-byte, including fields FireLens does not understand.
        assertEquals(before.json["futureTopLevel"], after.json["futureTopLevel"])
        assertEquals(before.json["conditions"], after.json["conditions"])
        assertEquals(before.parameter("rollout_flag")?.raw, after.parameter("rollout_flag")?.raw)
        assertEquals(before.parameter("max_items")?.raw, after.parameter("max_items")?.raw)
    }

    @Test
    fun editKeepsUnknownFieldsOnTheEditedParameter() {
        val after = template().withParameter(edit("max_items", "20", RcValueType.NUMBER, group = "checkout"), originalKey = "max_items")
        val raw = assertNotNull(after.parameter("max_items")).raw
        assertEquals(JsonObject(mapOf("x" to JsonPrimitive(1))), raw["futureField"])
        assertEquals("checkout", after.parameter("max_items")?.group)
    }

    @Test
    fun renamingAndMovingBetweenGroupsLeavesNoCopyBehind() {
        val after = template().withParameter(edit("max_cart_items", "10", RcValueType.NUMBER), originalKey = "max_items")
        assertNull(after.parameter("max_items"))
        assertNull(after.parameter("max_cart_items")?.group)
        assertEquals(1, after.parameters.count { it.key == "max_cart_items" })
    }

    @Test
    fun removingAGroupedParameter() {
        val after = template().withoutParameter("max_items")
        assertNull(after.parameter("max_items"))
        assertEquals(3, after.parameters.size)
        assertNotNull(after.groups.firstOrNull { it.name == "checkout" }, "the group itself is kept")
    }

    @Test
    fun publishBodyDropsOutputOnlyVersionButKeepsDescription() {
        val t = template()
        assertNull(t.publishBody(null)["version"])
        val withDescription = t.publishBody("Raise cart limit")
        val version = assertNotNull(withDescription["version"]).jsonObject
        assertEquals(setOf("description"), version.keys)
        assertEquals("Raise cart limit", version["description"]?.jsonPrimitive?.content)
        assertEquals(t.json["parameters"], withDescription["parameters"])
    }

    @Test
    fun specialValuesRoundTripVerbatim() {
        val raw = assertNotNull(template().parameter("rollout_flag")?.raw?.get("defaultValue")).jsonObject
        val value = assertIs<RcValue.Special>(RcValue.from(raw))
        assertEquals("rollout", value.kind)
        assertEquals(raw, value.toJson())
    }
}

class TemplateDiffTest {
    @Test
    fun identicalTemplatesHaveNoChanges() {
        assertTrue(TemplateDiffer.diff(template(), template()).isEmpty)
    }

    @Test
    fun detectsAddedRemovedAndModifiedParameters() {
        val before = template()
        val after = before
            .withParameter(edit("welcome_message", "Hi"), "welcome_message")
            .withParameter(edit("new_flag", "true", RcValueType.BOOLEAN), null)
            .withoutParameter("use_default")
        val changes = TemplateDiffer.diff(before, after).parameters.associate { it.key to it.type }
        assertEquals(
            mapOf("new_flag" to ChangeType.ADDED, "use_default" to ChangeType.REMOVED, "welcome_message" to ChangeType.MODIFIED),
            changes,
        )
    }

    @Test
    fun conditionReorderIsReportedBecauseItChangesEvaluation() {
        val before = template()
        val reordered = JsonObject(
            before.json + ("conditions" to kotlinx.serialization.json.JsonArray(before.json["conditions"]!!.let { it as kotlinx.serialization.json.JsonArray }.reversed())),
        )
        val diff = TemplateDiffer.diff(before, RcTemplate(reordered))
        assertTrue(diff.conditions.any { it.name == "(evaluation order)" })
    }
}

class TemplateValidatorTest {
    @Test
    fun keyRules() {
        assertNull(TemplateValidator.validateKey("feature_x_enabled"))
        assertNull(TemplateValidator.validateKey("_private"))
        assertNotNull(TemplateValidator.validateKey(""))
        assertNotNull(TemplateValidator.validateKey("1starts_with_digit"))
        assertNotNull(TemplateValidator.validateKey("has-dash"))
        assertNotNull(TemplateValidator.validateKey("a".repeat(257)))
    }

    @Test
    fun valueRulesByType() {
        assertNull(TemplateValidator.validateValue(RcValueType.NUMBER, " 3.5 "))
        assertNotNull(TemplateValidator.validateValue(RcValueType.NUMBER, "ten"))
        assertNull(TemplateValidator.validateValue(RcValueType.BOOLEAN, "TRUE"))
        assertNotNull(TemplateValidator.validateValue(RcValueType.BOOLEAN, "yes"))
        assertNull(TemplateValidator.validateValue(RcValueType.JSON, """{"a": [1, 2]}"""))
        assertNotNull(TemplateValidator.validateValue(RcValueType.JSON, """{"a": }"""))
        assertNull(TemplateValidator.validateValue(RcValueType.STRING, "anything"))
    }

    @Test
    fun editRejectsDuplicatesAndUnknownConditions() {
        val t = template()
        val duplicate = TemplateValidator.validateEdit(edit("welcome_message", "x"), t, originalKey = null)
        assertTrue(duplicate.any { it.blocking && "already exists" in it.message })

        val unknownCondition = TemplateValidator.validateEdit(
            edit("fresh", "x", conditional = listOf("android_users" to RcValue.Explicit("y"))), t, originalKey = null,
        )
        assertTrue(unknownCondition.any { "android_users" in it.message })

        val ok = TemplateValidator.validateEdit(edit("welcome_message", "x"), t, originalKey = "welcome_message")
        assertFalse(ok.any { it.blocking })
    }

    @Test
    fun wholeTemplateValidates() {
        assertTrue(TemplateValidator.validateTemplate(template()).isEmpty())
        val broken = template().withParameter(edit("max_items", "lots", RcValueType.NUMBER, group = "checkout"), "max_items")
        assertTrue(TemplateValidator.validateTemplate(broken).any { it.parameterKey == "max_items" })
    }
}
