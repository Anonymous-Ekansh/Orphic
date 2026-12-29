package org.aura.core

import kotlinx.serialization.Serializable

/** Local listener profile saved on this device. [sync] is kept for stored profile compatibility. */
@Serializable
data class ListenerProfile(
    val name: String,
    val sync: Boolean = false,
    val nickname: String? = null,
    // Older releases defaulted sync to true. Only an explicit choice enables the new counter.
    val countEnabled: Boolean = false,
) {
    init {
        require(validName(name) && name == name.trim())
        require(nickname == null || (nickname == nickname.trim() && nickname.length <= MAX_LENGTH && nickname.none { it.isISOControl() }))
    }

    internal fun countFields(version: String, timestamp: Any): Map<String, Any> {
        check(countEnabled)
        // The repository rules require a name. Use a constant, never profile data.
        return mapOf("name" to "Listener", "appVersion" to version, "lastActive" to timestamp)
    }

    companion object {
        const val MAX_LENGTH = 60
        fun validName(input: String): Boolean = input.isNotBlank() && input.length <= MAX_LENGTH &&
            input.none { it.isISOControl() }
    }
}
