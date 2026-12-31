package io.github.amianriouta.rulefinder.config.db

import org.jooq.JSONB
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/** Rule attributes are a JSON object; absent means empty. */
fun JsonMapper.attributes(value: JSONB?): Map<String, Any?> = value?.data()?.let { readValue<Map<String, Any?>>(it) } ?: emptyMap()
