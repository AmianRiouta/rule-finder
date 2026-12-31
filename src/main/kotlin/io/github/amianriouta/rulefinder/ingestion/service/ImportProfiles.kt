package io.github.amianriouta.rulefinder.ingestion.service

import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.ingestion.model.IngestionProperties
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfile
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfileLoader
import org.springframework.stereotype.Component

@Component
class ImportProfiles(
    properties: IngestionProperties,
) {
    private val loader = ImportProfileLoader(properties.profileDirs)

    fun get(name: String): ImportProfile =
        try {
            loader.load(name) ?: throw InvalidRequestException("Unknown import profile '$name'")
        } catch (e: IllegalArgumentException) {
            throw InvalidRequestException(e.message ?: "Invalid import profile '$name'")
        }
}
