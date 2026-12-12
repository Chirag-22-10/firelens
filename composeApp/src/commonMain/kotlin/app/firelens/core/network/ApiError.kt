package app.firelens.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Structured error for every Google API call. Messages never contain credentials. */
sealed class ApiError(message: String, val httpStatus: Int? = null, cause: Throwable? = null) : Exception(message, cause) {
    class BadRequest(message: String, val reason: String? = null) : ApiError(message, 400)
    class Unauthorized(message: String) : ApiError(message, 401)
    class Forbidden(
        message: String,
        val reason: String? = null,
        val activationUrl: String? = null,
    ) : ApiError(message, 403) {
        val isScopeInsufficient: Boolean
            get() = reason == "ACCESS_TOKEN_SCOPE_INSUFFICIENT" ||
                (message ?: "").contains("insufficient authentication scopes", ignoreCase = true)
        val isApiDisabled: Boolean
            get() = reason == "SERVICE_DISABLED" || reason == "accessNotConfigured"
    }
    class NotFound(message: String) : ApiError(message, 404)
    class Conflict(message: String) : ApiError(message, 409)
    class PreconditionFailed(message: String) : ApiError(message, 412)
    class RateLimited(message: String, val retryAfterSeconds: Long?) : ApiError(message, 429)
    class Server(status: Int, message: String) : ApiError(message, status)
    class Network(cause: Throwable?) : ApiError("Network unavailable. Showing cached data where possible.", null, cause)

    /** Required OAuth scopes have not been granted yet; the user must consent interactively. */
    class ConsentRequired(val scopes: Set<String>) : ApiError("Additional Google permission is required for this feature.")
    class NotSignedIn : ApiError("Sign in with Google to continue.")
    class AuthFailed(message: String) : ApiError(message)
    class Unknown(status: Int?, message: String) : ApiError(message, status)

    val title: String
        get() = when (this) {
            is BadRequest -> "Invalid request"
            is Unauthorized -> "Session expired"
            is Forbidden -> when {
                isApiDisabled -> "API not enabled"
                isScopeInsufficient -> "Permission not granted"
                else -> "Access denied"
            }
            is NotFound -> "Not found"
            is Conflict -> "Conflict"
            is PreconditionFailed -> "Changed elsewhere"
            is RateLimited -> "Rate limited"
            is Server -> "Google service error"
            is Network -> "Offline"
            is ConsentRequired -> "Permission required"
            is NotSignedIn -> "Signed out"
            is AuthFailed -> "Sign-in failed"
            is Unknown -> "Unexpected error"
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Maps an HTTP error response (Google JSON error format) to an [ApiError]. */
        fun fromResponse(status: Int, body: String, retryAfter: String? = null): ApiError {
            val err = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject }.getOrNull()
            val message = err?.get("message")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: defaultMessage(status)
            val details = (err?.get("details") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val errorInfo = details.firstOrNull { it["reason"] != null }
            val legacyReason = ((err?.get("errors") as? JsonArray)?.firstOrNull() as? JsonObject)
                ?.get("reason")?.jsonPrimitive?.contentOrNull
            val reason = errorInfo?.get("reason")?.jsonPrimitive?.contentOrNull ?: legacyReason
            val activationUrl = (errorInfo?.get("metadata") as? JsonObject)?.get("activationUrl")?.jsonPrimitive?.contentOrNull
            val code = err?.get("code")?.jsonPrimitive?.intOrNull ?: status
            return when (status) {
                400 -> BadRequest(message, reason)
                401 -> Unauthorized(message)
                403 -> Forbidden(message, reason, activationUrl)
                404 -> NotFound(message)
                409 -> Conflict(message)
                412 -> PreconditionFailed(message)
                429 -> RateLimited(message, retryAfter?.trim()?.toLongOrNull())
                in 500..599 -> Server(status, message)
                else -> Unknown(code, message)
            }
        }

        private fun defaultMessage(status: Int) = when (status) {
            400 -> "The request was rejected as invalid."
            401 -> "Your Google session expired. Please sign in again."
            403 -> "Your account does not have permission for this resource."
            404 -> "The requested resource does not exist."
            409 -> "The resource was modified concurrently."
            412 -> "The resource was changed by someone else since it was loaded."
            429 -> "Too many requests. Try again shortly."
            503 -> "The Google service is temporarily unavailable."
            else -> "Request failed with HTTP $status."
        }
    }
}

fun Throwable.asApiError(): ApiError =
    this as? ApiError ?: ApiError.Unknown(null, message ?: this::class.simpleName ?: "Unknown error")
