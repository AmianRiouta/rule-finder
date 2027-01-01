package io.github.amianriouta.rulefinder

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration
import org.springframework.scheduling.annotation.EnableScheduling
import java.nio.file.Path

// No users: clients authenticate with API keys (see config.security).
@SpringBootApplication(exclude = [UserDetailsServiceAutoConfiguration::class])
@ConfigurationPropertiesScan
@EnableScheduling
class RuleFinderApplication

fun main(args: Array<String>) {
    System.setProperty("org.jooq.no-logo", "true")
    System.setProperty("org.jooq.no-tips", "true")
    runApplication<RuleFinderApplication>(*args) {
        // The lowest precedence: environment variables and every other property source win over .env.
        // Only here, not in tests, so a developer's .env never changes what the tests see.
        setDefaultProperties(DotEnv.load(Path.of(".env")))
    }
}
