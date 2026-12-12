package app.firelens.core.data

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.connection.ConnectionProblem
import app.firelens.core.network.ApiError
import app.firelens.feature.analytics.AnalyticsNotLinkedException
import app.firelens.feature.crashlytics.CrashlyticsSetupException
import app.firelens.feature.remoteconfig.ConcurrentModificationException
import app.firelens.feature.remoteconfig.RemoteConfigWriteDisabledException

enum class ProblemKind { CONSENT, SETUP, API_DISABLED, PERMISSION, OFFLINE, CONFLICT, RECONNECT, NO_CONNECTION, ERROR }

data class UiProblem(
    val kind: ProblemKind,
    val title: String,
    val message: String,
    val scopes: Set<String> = emptySet(),
    val url: String? = null,
)

/** State of one independently-loaded block of a screen. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ready<T>(val result: DataResult<T>, val refreshing: Boolean = false) : Load<T>
    data class Problem(val problem: UiProblem) : Load<Nothing>

    val dataOrNull: T? get() = (this as? Ready<T>)?.result?.data
}

fun Throwable.toProblem(): UiProblem = when (this) {
    is ConnectionProblem.None -> UiProblem(ProblemKind.NO_CONNECTION, "No connection", message ?: "")
    is ConnectionProblem.AccountMismatch -> UiProblem(ProblemKind.RECONNECT, "Sign in again", message ?: "")
    is ApiError.ConsentRequired -> UiProblem(
        ProblemKind.CONSENT,
        title,
        if (GoogleScopes.CLOUD_PLATFORM in scopes) {
            "Google's Remote Config API only accepts the broad Google Cloud permission. It technically allows changes, but " +
                "FireLens stays read-only: nothing is published unless you turn on write mode in Settings and confirm each change."
        } else {
            "Grant read-only access to continue. FireLens asks only for the permissions each feature needs."
        },
        scopes = scopes,
    )
    is ApiError.Forbidden -> when {
        isApiDisabled -> UiProblem(ProblemKind.API_DISABLED, title, message ?: "", url = activationUrl)
        isScopeInsufficient -> UiProblem(ProblemKind.PERMISSION, title, "The granted OAuth scope is not sufficient for this API. ${message.orEmpty()}")
        else -> UiProblem(ProblemKind.PERMISSION, title, "Your Google account lacks IAM permission for this resource. ${message.orEmpty()}")
    }
    is ApiError.Network -> UiProblem(ProblemKind.OFFLINE, title, message ?: "")
    is ApiError -> UiProblem(ProblemKind.ERROR, title, message ?: "")
    is AnalyticsNotLinkedException -> UiProblem(ProblemKind.SETUP, "Analytics not linked", message ?: "")
    is CrashlyticsSetupException.TableMissing -> UiProblem(
        ProblemKind.SETUP,
        "Crashlytics export not found",
        (message ?: "") + if (available.isNotEmpty()) "\n\nTables in dataset: ${available.take(10).joinToString()}" else "",
    )
    is CrashlyticsSetupException -> UiProblem(ProblemKind.SETUP, "Crashlytics setup needed", message ?: "")
    is RemoteConfigWriteDisabledException -> UiProblem(ProblemKind.PERMISSION, "Read-only mode", message ?: "")
    is ConcurrentModificationException -> UiProblem(ProblemKind.CONFLICT, "Concurrent modification", message ?: "")
    is IllegalArgumentException -> UiProblem(ProblemKind.ERROR, "Invalid input", message ?: "")
    else -> UiProblem(ProblemKind.ERROR, "Something went wrong", message ?: this::class.simpleName.orEmpty())
}
