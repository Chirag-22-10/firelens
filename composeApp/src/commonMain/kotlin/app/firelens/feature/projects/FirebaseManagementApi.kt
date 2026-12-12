package app.firelens.feature.projects

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.network.GoogleApiClient
import kotlinx.serialization.Serializable

@Serializable
data class FirebaseProject(
    val projectId: String,
    val displayName: String? = null,
    val projectNumber: String? = null,
    val state: String? = null,
) {
    val title: String get() = displayName?.takeIf { it.isNotBlank() } ?: projectId
}

enum class AppPlatform { ANDROID, IOS, WEB, UNKNOWN }

@Serializable
data class FirebaseApp(
    val appId: String,
    val displayName: String? = null,
    val platform: String? = null,
    /** Package name (Android), bundle ID (iOS) or web app id. */
    val namespace: String? = null,
    val state: String? = null,
) {
    val appPlatform: AppPlatform get() = AppPlatform.entries.firstOrNull { it.name == platform } ?: AppPlatform.UNKNOWN
    val title: String get() = displayName?.takeIf { it.isNotBlank() } ?: namespace ?: appId
}

@Serializable
data class ListProjectsResponse(val results: List<FirebaseProject> = emptyList(), val nextPageToken: String? = null)

@Serializable
data class SearchAppsResponse(val apps: List<FirebaseApp> = emptyList(), val nextPageToken: String? = null)

@Serializable
data class AnalyticsProperty(val id: String, val displayName: String? = null, val analyticsAccountId: String? = null)

@Serializable
data class StreamMapping(val app: String? = null, val streamId: String? = null, val measurementId: String? = null)

@Serializable
data class AnalyticsDetails(
    val analyticsProperty: AnalyticsProperty? = null,
    val streamMappings: List<StreamMapping> = emptyList(),
) {
    /** The GA4 data stream for a Firebase app (`app` is "projects/{p}/androidApps/{appId}" etc.). */
    fun streamFor(appId: String): String? = streamMappings.firstOrNull { it.app?.endsWith("/$appId") == true }?.streamId
}

/** Firebase Management API v1beta1 (official, read-only usage here). */
class FirebaseManagementApi(private val client: GoogleApiClient) {
    private val base = "https://firebase.googleapis.com/v1beta1"

    suspend fun listProjects(): List<FirebaseProject> = client.paginate(
        fetch = { token ->
            client.get(
                "$base/projects",
                GoogleScopes.SIGN_IN,
                ListProjectsResponse.serializer(),
                buildList {
                    add("pageSize" to "100")
                    token?.let { add("pageToken" to it) }
                },
            )
        },
        items = { it.results },
        nextToken = { it.nextPageToken },
    ).filter { it.state != "DELETED" }

    suspend fun listApps(projectId: String): List<FirebaseApp> = client.paginate(
        fetch = { token ->
            client.get(
                "$base/projects/$projectId:searchApps",
                GoogleScopes.SIGN_IN,
                SearchAppsResponse.serializer(),
                buildList {
                    add("pageSize" to "100")
                    token?.let { add("pageToken" to it) }
                },
            )
        },
        items = { it.apps },
        nextToken = { it.nextPageToken },
    ).filter { it.state != "DELETED" }

    /** Returns 404 when Google Analytics is not linked to the project. */
    suspend fun analyticsDetails(projectId: String): AnalyticsDetails =
        client.get("$base/projects/$projectId/analyticsDetails", GoogleScopes.SIGN_IN, AnalyticsDetails.serializer())
}
