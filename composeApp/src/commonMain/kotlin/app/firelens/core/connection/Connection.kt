package app.firelens.core.connection

import app.firelens.core.auth.GoogleScopes
import kotlinx.serialization.Serializable

/**
 * A saved link to one Firebase project, reached through the user's Google sign-in.
 * Access tokens are never stored here: the platform renews them on demand.
 */
@Serializable
data class Connection(
    val id: String,
    val name: String,
    val projectId: String,
    /** Google account this connection was created with. */
    val accountEmail: String? = null,
    val projectDisplayName: String? = null,
    val grantedScopes: Set<String> = emptySet(),
    val createdAt: Long = 0,
    val lastUsedAt: Long = 0,
    /** Result of the last successful access check, for display in the connection list. */
    val lastTest: CapabilityReport? = null,
) {
    val title: String get() = name.ifBlank { projectDisplayName ?: projectId }

    /** Initials for the avatar: "My App Prod" -> "MA". */
    val initials: String
        get() = title.split(' ', '-', '_').filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifBlank { "?" }
}

/** What a connection's credentials can actually do, probed against the real APIs. */
@Serializable
data class CapabilityReport(
    val checkedAt: Long,
    val capabilities: List<Capability>,
) {
    val availableCount: Int get() = capabilities.count { it.status == CapabilityStatus.AVAILABLE }
}

enum class CapabilityStatus { AVAILABLE, NO_PERMISSION, NOT_CONFIGURED, UNKNOWN }

@Serializable
data class Capability(
    val feature: Feature,
    val status: CapabilityStatus,
    val detail: String? = null,
) {
    val label: String get() = feature.label
}

@Serializable
enum class Feature(val label: String, val api: String) {
    PROJECT("Project & apps", "Firebase Management API"),
    REMOTE_CONFIG("Remote Config", "Firebase Remote Config REST API"),
    ANALYTICS("Analytics & releases", "Google Analytics Data API"),
    CRASHLYTICS("Crashlytics", "BigQuery export"),
    USAGE("Usage & quotas", "Cloud Monitoring / Service Usage"),
    ;

    /** Scopes this feature needs. */
    val scopes: Set<String> get() = when (this) {
        PROJECT -> setOf(GoogleScopes.FIREBASE_READONLY)
        REMOTE_CONFIG -> GoogleScopes.REMOTE_CONFIG
        ANALYTICS -> GoogleScopes.ANALYTICS
        CRASHLYTICS -> GoogleScopes.CRASHLYTICS_BIGQUERY
        USAGE -> GoogleScopes.USAGE
    }
}

/** Why a request cannot proceed, so the UI can offer the right remedy. */
sealed class ConnectionProblem(message: String) : IllegalStateException(message) {
    class None : ConnectionProblem("No connection selected. Add a Firebase connection to continue.")
    class AccountMismatch(val expected: String?) :
        ConnectionProblem("Sign in with ${expected ?: "the connected Google account"} to use this connection.")
}
