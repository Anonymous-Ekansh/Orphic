package org.aura.core

import kotlinx.serialization.Serializable

/** Local listener profile saved on this device. [sync] is kept for stored profile compatibility. */
@Serializable
data class ListenerProfile(
    val name: String,
    val sync: Boolean = false,
    val nickname: String? = null,
) {
    init {
        require(validName(name) && name == name.trim())
        require(nickname == null || (nickname == nickname.trim() && nickname.length <= MAX_LENGTH && nickname.none { it.isISOControl() }))
    }

    companion object {
        const val MAX_LENGTH = 60
        fun validName(input: String): Boolean = input.isNotBlank() && input.length <= MAX_LENGTH &&
            input.none { it.isISOControl() }
    }
}
