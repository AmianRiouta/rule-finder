package io.github.amianriouta.rulefinder

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration

// No users: clients authenticate with API keys (see the security package).
@SpringBootApplication(exclude = [UserDetailsServiceAutoConfiguration::class])
class RuleFinderApplication

fun main(args: Array<String>) {
    System.setProperty("org.jooq.no-logo", "true")
    System.setProperty("org.jooq.no-tips", "true")
    runApplication<RuleFinderApplication>(*args)
}
