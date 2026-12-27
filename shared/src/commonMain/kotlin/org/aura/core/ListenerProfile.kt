package org.aura.core

import kotlinx.serialization.Serializable

/** The Firebase UID belongs to the installation and is managed by Firebase Auth. */
@Serializable
data class ListenerProfile(
    val name: String,
    val sync: Boolean,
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
