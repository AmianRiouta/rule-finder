package io.github.amianriouta.rulefinder.ingestion.service

import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.ingestion.model.IngestionProperties
import io.github.amianriouta.rulefinder.ingestion.model.ProfileSummary
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfile
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfileLoader
import io.github.amianriouta.rulefinder.ingestion.profile.MAIN_PART
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class ImportProfiles(
    properties: IngestionProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val loader = ImportProfileLoader(properties.profileDirs)

    /** The valid profiles, by name. An invalid profile is left out and logged. */
    fun list(): List<ProfileSummary> =
        loader.names().mapNotNull { name ->
            try {
                loader.load(name)?.let { profile ->
                    ProfileSummary(
                        name = profile.name,
                        format = profile.format,
                        scope = profile.scope,
                        lang = profile.lang,
                        parts =
                            listOf(MAIN_PART) +
                                profile.csv
                                    ?.joins
                                    ?.map { it.part }
                                    .orEmpty(),
                    )
                }
            } catch (e: IllegalArgumentException) {
                log.warn("Import profile {} is invalid: {}", name, e.message)
                null
            }
        }

    fun get(name: String): ImportProfile =
        try {
            loader.load(name) ?: throw InvalidRequestException("Unknown import profile '$name'")
        } catch (e: IllegalArgumentException) {
            throw InvalidRequestException(e.message ?: "Invalid import profile '$name'")
        }
}
