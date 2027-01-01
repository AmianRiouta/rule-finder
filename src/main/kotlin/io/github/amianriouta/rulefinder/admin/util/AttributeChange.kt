package io.github.amianriouta.rulefinder.admin.util

/** One attribute before and after a change, for display. */
data class AttributeChange(
    val name: String,
    val old: Any?,
    val new: Any?,
) {
    companion object {
        /** Every attribute of either side, or only those that differ. */
        fun between(
            old: Map<String, Any?>?,
            new: Map<String, Any?>?,
            onlyChanged: Boolean,
        ): List<AttributeChange> =
            (old?.keys.orEmpty() + new?.keys.orEmpty())
                .sorted()
                .distinct()
                .map { AttributeChange(it, old?.get(it), new?.get(it)) }
                .filter { !onlyChanged || it.old != it.new }
    }
}
