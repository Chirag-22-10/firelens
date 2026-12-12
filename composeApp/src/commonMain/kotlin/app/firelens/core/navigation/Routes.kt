package app.firelens.core.navigation

import kotlinx.serialization.Serializable

/** Type-safe navigation destinations. */
object Routes {
    // Bottom navigation
    @Serializable data object Overview
    @Serializable data object Crashes
    @Serializable data object Releases
    @Serializable data object RemoteConfig
    @Serializable data object More

    // Detail screens
    @Serializable data class CrashIssue(val issueJson: String)
    @Serializable data class RcParameter(val key: String? = null)
    @Serializable data object RcReview
    @Serializable data object RcHistory
    @Serializable data class RcCompare(val versionA: String, val versionB: String?)
    @Serializable data object RcBackups
    @Serializable data object RcImportExport
    @Serializable data object Analytics
    @Serializable data object Usage
    @Serializable data object Alerts
    @Serializable data object Projects
    @Serializable data object Connections
    @Serializable data class ConnectionEditor(val connectionId: String? = null)
    @Serializable data object Settings
    @Serializable data object Account
}
