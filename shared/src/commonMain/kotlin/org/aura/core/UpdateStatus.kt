package org.aura.core

sealed interface UpdateStatus {
    data class UpToDate(val currentVersion: String) : UpdateStatus
    data class Available(val version: String, val url: String, val notes: String?) : UpdateStatus
    data class Unavailable(val message: String) : UpdateStatus
}
