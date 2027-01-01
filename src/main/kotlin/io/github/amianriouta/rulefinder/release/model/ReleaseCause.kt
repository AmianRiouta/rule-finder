package io.github.amianriouta.rulefinder.release.model

/** Why a release was created. Stored by name in `ruleset_release.cause`. */
enum class ReleaseCause {
    PUBLICATION,
    OVERRIDE_CREATED,
    OVERRIDE_UPDATED,
    OVERRIDE_DELETED,
}
