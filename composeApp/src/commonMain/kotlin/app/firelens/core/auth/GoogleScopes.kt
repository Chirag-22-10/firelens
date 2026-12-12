package app.firelens.core.auth

/**
 * OAuth scopes, requested incrementally with least privilege.
 * Scope requirements were taken from the official Google API discovery documents.
 */
object GoogleScopes {
    const val OPENID = "openid"
    const val EMAIL = "https://www.googleapis.com/auth/userinfo.email"
    const val PROFILE = "https://www.googleapis.com/auth/userinfo.profile"

    /** Firebase Management API (projects, apps, analytics details): read-only. */
    const val FIREBASE_READONLY = "https://www.googleapis.com/auth/firebase.readonly"

    /** Google Analytics Data + Admin API: read-only. */
    const val ANALYTICS_READONLY = "https://www.googleapis.com/auth/analytics.readonly"

    /** BigQuery jobs.query/datasets/tables and Service Usage quota metrics: read-only Cloud scope. */
    const val CLOUD_PLATFORM_READONLY = "https://www.googleapis.com/auth/cloud-platform.read-only"

    /** Cloud Monitoring time series (API request counts, quota usage). */
    const val MONITORING_READ = "https://www.googleapis.com/auth/monitoring.read"

    /**
     * The only scope the Remote Config REST API accepts (per its discovery document). It is broad,
     * so it is never requested at sign-in: Remote Config asks for it, with an explanation, on first use.
     * (firebase.remoteconfig is documented for service accounts only; Google rejects it for user sign-in
     * with "invalid_scope".)
     */
    const val CLOUD_PLATFORM = "https://www.googleapis.com/auth/cloud-platform"

    val SIGN_IN: Set<String> = setOf(OPENID, EMAIL, PROFILE, FIREBASE_READONLY)
    val ANALYTICS: Set<String> = setOf(ANALYTICS_READONLY)
    val CRASHLYTICS_BIGQUERY: Set<String> = setOf(CLOUD_PLATFORM_READONLY)
    val USAGE: Set<String> = setOf(MONITORING_READ, CLOUD_PLATFORM_READONLY)

    val REMOTE_CONFIG: Set<String> = setOf(CLOUD_PLATFORM)

    /**
     * Everything the dashboard reads, requested once at sign-in so the main screens load without
     * further prompts. All read-only; Remote Config's broader scope is requested separately on first use.
     */
    val DASHBOARD: Set<String> = SIGN_IN + ANALYTICS + CRASHLYTICS_BIGQUERY + USAGE

    fun describe(scope: String): String = when (scope) {
        OPENID, EMAIL, PROFILE -> "Your Google account identity"
        FIREBASE_READONLY -> "View your Firebase projects and apps"
        ANALYTICS_READONLY -> "View Google Analytics reports"
        CLOUD_PLATFORM_READONLY -> "View Google Cloud data (BigQuery crash exports, quotas)"
        MONITORING_READ -> "View Cloud Monitoring usage metrics"
        CLOUD_PLATFORM -> "View and manage Google Cloud data (required by the Remote Config API)"
        else -> scope.substringAfterLast('/')
    }
}

