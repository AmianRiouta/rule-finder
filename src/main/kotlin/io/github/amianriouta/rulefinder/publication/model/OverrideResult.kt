package io.github.amianriouta.rulefinder.publication.model

enum class OverrideResult {
    /** A new release records the override. */
    SAVED,

    /** Same text, reason and source text as the current override: no release. */
    UNCHANGED,

    /** The rule is not in the published content. */
    RULE_NOT_FOUND,
}
