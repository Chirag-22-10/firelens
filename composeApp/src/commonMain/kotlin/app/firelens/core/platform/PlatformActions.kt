package app.firelens.core.platform

/** Small platform services the shared UI needs. */
interface PlatformActions {
    val platformName: String

    /** True for debug builds; enables request-metadata logging (never tokens or bodies). */
    val isDebugBuild: Boolean
    fun copyToClipboard(label: String, text: String)
    fun readClipboard(): String?

    /** Opens the system share sheet (used for exporting JSON). */
    fun share(title: String, text: String)
    fun openUrl(url: String)

    /** Requests notification permission where the OS requires it. Returns whether notifications are allowed. */
    suspend fun requestNotificationPermission(): Boolean

    /** Posts a local notification. No-op when permission is missing. */
    fun notify(id: Int, title: String, message: String)
}
