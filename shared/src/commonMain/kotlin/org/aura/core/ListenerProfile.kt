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
    // Old anonymous installations omitted this field. Never opt them into sending names on upgrade.
    val shareProfile: Boolean = !countEnabled,
) {
    init {
        require(validName(name) && name == name.trim())
        require(nickname == null || (nickname == nickname.trim() && nickname.length <= MAX_LENGTH && nickname.none { it.isISOControl() }))
    }

    internal fun countFields(version: String, timestamp: Any): Map<String, Any> {
        check(countEnabled)
        return buildMap {
            put("name", if (shareProfile) name else "Listener")
            if (shareProfile) nickname?.takeIf { it.isNotBlank() }?.let { put("nickname", it) }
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
