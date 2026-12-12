package app.firelens.feature.remoteconfig

enum class ChangeType { ADDED, REMOVED, MODIFIED }

data class FieldChange(val field: String, val before: String?, val after: String?)

data class ParameterChange(
    val key: String,
    val type: ChangeType,
    val fields: List<FieldChange>,
)

data class ConditionChange(val name: String, val type: ChangeType, val fields: List<FieldChange>)

data class GroupChange(val name: String, val type: ChangeType, val fields: List<FieldChange>)

data class TemplateDiff(
    val parameters: List<ParameterChange>,
    val conditions: List<ConditionChange>,
    val groups: List<GroupChange>,
) {
    val isEmpty: Boolean get() = parameters.isEmpty() && conditions.isEmpty() && groups.isEmpty()
    val totalChanges: Int get() = parameters.size + conditions.size + groups.size
}

/** Computes a human-readable difference between two templates (before -> after). */
object TemplateDiffer {
    fun diff(before: RcTemplate, after: RcTemplate): TemplateDiff {
        val b = before.parameters.associateBy { it.key }
        val a = after.parameters.associateBy { it.key }
        val params = (b.keys + a.keys).sorted().mapNotNull { key ->
            val old = b[key]
            val new = a[key]
            when {
                old == null && new != null -> ParameterChange(key, ChangeType.ADDED, paramFields(null, new))
                old != null && new == null -> ParameterChange(key, ChangeType.REMOVED, paramFields(old, null))
                old != null && new != null -> paramFields(old, new).takeIf { it.isNotEmpty() || old.raw != new.raw }
                    ?.let { ParameterChange(key, ChangeType.MODIFIED, it.ifEmpty { listOf(FieldChange("other fields", "…", "changed")) }) }
                else -> null
            }
        }

        val bc = before.conditions.associateBy { it.name }
        val ac = after.conditions.associateBy { it.name }
        val conditionOrderChanged = before.conditions.map { it.name } != after.conditions.map { it.name } &&
            bc.keys == ac.keys
        val conditions = (bc.keys + ac.keys).sorted().mapNotNull { name ->
            val old = bc[name]
            val new = ac[name]
            when {
                old == null && new != null -> ConditionChange(name, ChangeType.ADDED, listOf(FieldChange("expression", null, new.expression)))
                old != null && new == null -> ConditionChange(name, ChangeType.REMOVED, listOf(FieldChange("expression", old.expression, null)))
                old != null && new != null -> buildList {
                    if (old.expression != new.expression) add(FieldChange("expression", old.expression, new.expression))
                    if (old.tagColor != new.tagColor) add(FieldChange("tag color", old.tagColor, new.tagColor))
                }.takeIf { it.isNotEmpty() }?.let { ConditionChange(name, ChangeType.MODIFIED, it) }
                else -> null
            }
        } + if (conditionOrderChanged) {
            listOf(
                ConditionChange(
                    "(evaluation order)",
                    ChangeType.MODIFIED,
                    listOf(FieldChange("order", before.conditions.joinToString { it.name }, after.conditions.joinToString { it.name })),
                ),
            )
        } else emptyList()

        val bg = before.groups.associateBy { it.name }
        val ag = after.groups.associateBy { it.name }
        val groups = (bg.keys + ag.keys).sorted().mapNotNull { name ->
            val old = bg[name]
            val new = ag[name]
            when {
                old == null && new != null -> GroupChange(name, ChangeType.ADDED, emptyList())
                old != null && new == null -> GroupChange(name, ChangeType.REMOVED, emptyList())
                old != null && new != null -> buildList {
                    if (old.description != new.description) add(FieldChange("description", old.description, new.description))
                    val removed = old.parameterKeys - new.parameterKeys.toSet()
                    val added = new.parameterKeys - old.parameterKeys.toSet()
                    if (added.isNotEmpty() || removed.isNotEmpty()) {
                        add(FieldChange("members", removed.joinToString().ifEmpty { null }, added.joinToString().ifEmpty { null }))
                    }
                }.takeIf { it.isNotEmpty() }?.let { GroupChange(name, ChangeType.MODIFIED, it) }
                else -> null
            }
        }
        return TemplateDiff(params, conditions, groups)
    }

    private fun paramFields(old: RcParameter?, new: RcParameter?): List<FieldChange> = buildList {
        fun cmp(field: String, x: String?, y: String?) {
            if (x != y) add(FieldChange(field, x, y))
        }
        cmp("default value", old?.defaultValue?.display, new?.defaultValue?.display)
        cmp("value type", old?.valueType?.label, new?.valueType?.label)
        cmp("description", old?.description, new?.description)
        cmp("group", old?.group, new?.group)
        val oc = old?.conditionalValues?.toMap().orEmpty()
        val nc = new?.conditionalValues?.toMap().orEmpty()
        (oc.keys + nc.keys).forEach { c -> cmp("when \"$c\"", oc[c]?.display, nc[c]?.display) }
    }
}
