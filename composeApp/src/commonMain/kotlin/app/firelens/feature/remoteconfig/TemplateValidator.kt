package app.firelens.feature.remoteconfig

data class ValidationIssue(val parameterKey: String?, val message: String, val blocking: Boolean = true)

/** Local checks run before calling the server's validateOnly endpoint. */
object TemplateValidator {
    private val keyRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private const val MAX_KEY_LENGTH = 256

    fun validateKey(key: String): String? = when {
        key.isBlank() -> "Key is required"
        key.length > MAX_KEY_LENGTH -> "Key must be at most $MAX_KEY_LENGTH characters"
        !keyRegex.matches(key) -> "Key must start with a letter or underscore and contain only letters, digits and underscores"
        else -> null
    }

    fun validateValue(type: RcValueType, value: String): String? = when (type) {
        RcValueType.JSON -> (JsonTools.validate(value) as? JsonCheck.Invalid)?.display
        RcValueType.NUMBER -> if (value.trim().toDoubleOrNull() == null) "\"$value\" is not a number" else null
        RcValueType.BOOLEAN -> if (value.trim().lowercase() !in BOOLEANS) "Boolean values must be true or false" else null
        else -> null
    }

    fun validateEdit(edit: RcParameterEdit, template: RcTemplate, originalKey: String?): List<ValidationIssue> = buildList {
        validateKey(edit.key)?.let { add(ValidationIssue(edit.key, it)) }
        if (edit.key != originalKey && template.parameter(edit.key) != null) {
            add(ValidationIssue(edit.key, "A parameter named \"${edit.key}\" already exists"))
        }
        if (edit.defaultValue == null) add(ValidationIssue(edit.key, "A default value is required", blocking = false))
        val conditionNames = template.conditions.map { it.name }.toSet()
        (listOfNotNull(edit.defaultValue?.let { "default" to it }) + edit.conditionalValues).forEach { (label, value) ->
            if (value is RcValue.Explicit) {
                validateValue(edit.valueType, value.value)?.let { add(ValidationIssue(edit.key, "$label: $it")) }
            }
            if (label != "default" && label !in conditionNames) {
                add(ValidationIssue(edit.key, "Condition \"$label\" does not exist in this template"))
            }
        }
    }

    fun validateTemplate(template: RcTemplate): List<ValidationIssue> = buildList {
        val seen = mutableSetOf<String>()
        val conditionNames = template.conditions.map { it.name }.toSet()
        template.parameters.forEach { p ->
            if (!seen.add(p.key)) add(ValidationIssue(p.key, "Parameter \"${p.key}\" appears more than once"))
            validateKey(p.key)?.let { add(ValidationIssue(p.key, it)) }
            (listOfNotNull(p.defaultValue?.let { "default" to it }) + p.conditionalValues).forEach { (label, v) ->
                if (v is RcValue.Explicit) validateValue(p.valueType, v.value)?.let { add(ValidationIssue(p.key, "$label: $it")) }
                if (label != "default" && label !in conditionNames) add(ValidationIssue(p.key, "Unknown condition \"$label\""))
            }
        }
    }

    private val BOOLEANS = setOf("true", "false")
}
