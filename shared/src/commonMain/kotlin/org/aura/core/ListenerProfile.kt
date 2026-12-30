package org.aura.core

import kotlinx.serialization.Serializable

/** Local listener profile saved on this device. [sync] is kept for stored profile compatibility. */
@Serializable
data class ListenerProfile(
    val name: String,
    val sync: Boolean = false,
    val nickname: String? = null,
    // Enabled by default on fresh installs and upgrades that did not set this field.
    val countEnabled: Boolean = true,
) {
    init {
        require(validName(name) && name == name.trim())
        require(nickname == null || (nickname == nickname.trim() && nickname.length <= MAX_LENGTH && nickname.none { it.isISOControl() }))
    }

    internal fun countFields(version: String, timestamp: Any): Map<String, Any> {
        check(countEnabled)
        return buildMap {
            put("name", name)
            nickname?.takeIf { it.isNotBlank() }?.let { put("nickname", it) }
            put("appVersion", version)
            put("lastActive", timestamp)
        }
    }

    companion object {
        const val MAX_LENGTH = 60
        fun validName(input: String): Boolean = input.isNotBlank() && input.length <= MAX_LENGTH &&
            input.none { it.isISOControl() }
    }
}
