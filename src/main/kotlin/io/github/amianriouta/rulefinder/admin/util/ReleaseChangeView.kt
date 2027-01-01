package io.github.amianriouta.rulefinder.admin.util

import io.github.amianriouta.rulefinder.publication.model.ChangeType
import io.github.amianriouta.rulefinder.release.model.RuleChange
import io.github.amianriouta.rulefinder.release.model.RuleVersion

/** A rule changed by a release, as the release page shows it. */
data class ReleaseChangeView(
    val change: RuleChange,
    val title: List<WordDiff.Segment>,
    val body: List<WordDiff.Segment>,
    val attributes: List<AttributeChange>,
) {
    companion object {
        fun of(change: RuleChange) =
            ReleaseChangeView(
                change,
                WordDiff.of(change.old?.title, change.new?.title),
                WordDiff.of(change.old?.body, change.new?.body),
                AttributeChange.between(change.old?.attributes, change.new?.attributes, onlyChanged = change.change == ChangeType.CHANGED),
            )
    }
}

/** The difference between two versions of a rule, chosen on its page. */
data class VersionDiff(
    val from: RuleVersion,
    val to: RuleVersion,
    val title: List<WordDiff.Segment>,
    val body: List<WordDiff.Segment>,
    val attributes: List<AttributeChange>,
) {
    companion object {
        fun of(
            from: RuleVersion,
            to: RuleVersion,
        ) = VersionDiff(
            from,
            to,
            WordDiff.of(from.title, to.title),
            WordDiff.of(from.body, to.body),
            AttributeChange.between(from.attributes, to.attributes, onlyChanged = true),
        )
    }
}
