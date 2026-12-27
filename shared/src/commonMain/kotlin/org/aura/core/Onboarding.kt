package org.aura.core

/** Logical steps in Orphic's first-run setup flow. */
enum class OnboardingStep {
    Welcome,
    Permissions,
    Personalise,
    Account,
}

/** Capabilities surfaced during setup so listeners can understand what Orphic uses and why. */
enum class PermissionKey {
    Notifications,
    LocalFiles,
    BackgroundPlayback,
    Network,
}

enum class PermissionState {
    /** Runtime permission granted by the listener. */
    Granted,

    /** Managed automatically by the OS or granted per file through the system picker. */
    System,

    /** Optional runtime permission that can be requested on tap. */
    NeedsPrompt,
}

data class PermissionEntry(
    val key: PermissionKey,
    val title: String,
    val summary: String,
    val state: PermissionState,
)
