package io.github.amianriouta.rulefinder.ingestion.model

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path

@ConfigurationProperties("rulefinder.ingestion")
data class IngestionProperties(
    /** Directories searched, in order, for `<profile>.yml`. Real profiles belong in the git-ignored `data/`. */
    val profileDirs: List<Path> = listOf(Path.of("data/profiles")),
    /** Imports parsed at the same time. */
    val parallelImports: Int = 2,
    /** Imports waiting to be parsed; beyond that, uploads are refused with 503. */
    val queueCapacity: Int = 10,
)
