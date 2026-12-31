package io.github.amianriouta.rulefinder.config.security

import java.security.MessageDigest

enum class Role { READER, ADMIN }

/** Who a key belongs to: its role and a name such as `reader-2`, which never reveals the key. */
data class ApiKeyIdentity(
    val role: Role,
    val name: String,
)

/**
 * Resolves an API key to its role. Keys are kept only as SHA-256 digests and every lookup compares
 * against all of them in constant time, so timing does not reveal which key, or how much of it, matched.
 */
class ApiKeyRegistry(
    keysByRole: Map<Role, List<String>>,
) {
    private val entries: List<Pair<ByteArray, ApiKeyIdentity>>

    init {
        val all = keysByRole.flatMap { (role, keys) -> keys.filter { it.isNotBlank() }.map { it.trim() to role } }
        require(all.all { it.first.length >= MIN_KEY_LENGTH }) {
            "Every API key must be at least $MIN_KEY_LENGTH characters long"
        }
        require(all.map { it.first }.toSet().size == all.size) { "API keys must be unique across roles" }
        entries =
            all.groupBy({ it.second }, { it.first }).flatMap { (role, keys) ->
                keys.mapIndexed { index, key -> digest(key) to ApiKeyIdentity(role, "${role.name.lowercase()}-${index + 1}") }
            }
    }

    val isEmpty: Boolean get() = entries.isEmpty()

    fun roleOf(candidate: String): Role? = identify(candidate)?.role

    fun identify(candidate: String): ApiKeyIdentity? {
        val candidateDigest = digest(candidate)
        var match: ApiKeyIdentity? = null
        for ((keyDigest, identity) in entries) {
            if (MessageDigest.isEqual(keyDigest, candidateDigest)) match = identity
        }
        return match
    }

    private fun digest(value: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())

    companion object {
        const val MIN_KEY_LENGTH = 32
    }
}
