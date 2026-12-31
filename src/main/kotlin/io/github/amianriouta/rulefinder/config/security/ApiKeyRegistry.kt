package io.github.amianriouta.rulefinder.config.security

import java.security.MessageDigest

enum class Role { READER, ADMIN }

/**
 * Resolves an API key to its role. Keys are kept only as SHA-256 digests and every lookup compares
 * against all of them in constant time, so timing does not reveal which key, or how much of it, matched.
 */
class ApiKeyRegistry(
    keysByRole: Map<Role, List<String>>,
) {
    private val entries: List<Pair<ByteArray, Role>>

    init {
        val all = keysByRole.flatMap { (role, keys) -> keys.filter { it.isNotBlank() }.map { it.trim() to role } }
        require(all.all { it.first.length >= MIN_KEY_LENGTH }) {
            "Every API key must be at least $MIN_KEY_LENGTH characters long"
        }
        require(all.map { it.first }.toSet().size == all.size) { "API keys must be unique across roles" }
        entries = all.map { (key, role) -> digest(key) to role }
    }

    val isEmpty: Boolean get() = entries.isEmpty()

    fun roleOf(candidate: String): Role? {
        val candidateDigest = digest(candidate)
        var match: Role? = null
        for ((keyDigest, role) in entries) {
            if (MessageDigest.isEqual(keyDigest, candidateDigest)) match = role
        }
        return match
    }

    private fun digest(value: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())

    companion object {
        const val MIN_KEY_LENGTH = 32
    }
}
