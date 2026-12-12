package app.firelens.core.data

import app.firelens.core.database.CacheDao
import app.firelens.core.database.CacheEntity
import app.firelens.core.network.ApiError
import app.firelens.core.util.nowMillis
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** Where cached data belongs: never shared across accounts or projects. */
data class CacheScope(val accountId: String, val projectId: String)

/** Data plus provenance, so UI can show "last synced" and stale/offline indicators. */
data class DataResult<T>(
    val data: T,
    val fetchedAt: Long,
    val fromCache: Boolean,
    /** Set when fresh data could not be loaded and [data] is a cached copy. */
    val refreshError: ApiError? = null,
) {
    val isStale: Boolean get() = refreshError != null || nowMillis() - fetchedAt > STALE_AFTER_MS

    fun <R> map(transform: (T) -> R) = DataResult(transform(data), fetchedAt, fromCache, refreshError)

    companion object {
        const val STALE_AFTER_MS = 6 * 60 * 60 * 1000L
    }
}

class CacheStore(private val dao: CacheDao) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    suspend fun <T> read(scope: CacheScope, kind: String, key: String, serializer: KSerializer<T>): Pair<T, Long>? {
        val entity = dao.get(scope.accountId, scope.projectId, kind, key) ?: return null
        val value = runCatching { json.decodeFromString(serializer, entity.json) }.getOrNull() ?: return null
        return value to entity.fetchedAt
    }

    suspend fun <T> write(scope: CacheScope, kind: String, key: String, serializer: KSerializer<T>, value: T) {
        dao.put(CacheEntity(scope.accountId, scope.projectId, kind, key, json.encodeToString(serializer, value), nowMillis()))
    }

    /**
     * Network-first fetch that falls back to cache. With [preferCacheMaxAgeMs] a sufficiently fresh cached value
     * is returned without a request (quota-aware). Throws when neither network nor cache can provide data.
     */
    suspend fun <T> fetch(
        scope: CacheScope,
        kind: String,
        key: String,
        serializer: KSerializer<T>,
        force: Boolean = false,
        preferCacheMaxAgeMs: Long = 0,
        loader: suspend () -> T,
    ): DataResult<T> {
        val cached = read(scope, kind, key, serializer)
        if (!force && cached != null && preferCacheMaxAgeMs > 0 && nowMillis() - cached.second < preferCacheMaxAgeMs) {
            return DataResult(cached.first, cached.second, fromCache = true)
        }
        return try {
            val fresh = loader()
            write(scope, kind, key, serializer, fresh)
            DataResult(fresh, nowMillis(), fromCache = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            val fallbackAllowed = e is ApiError.Network || e is ApiError.Server || e is ApiError.RateLimited
            if (cached != null && fallbackAllowed) DataResult(cached.first, cached.second, fromCache = true, refreshError = e) else throw e
        }
    }

    suspend fun clearAccount(accountId: String) = dao.clearAccount(accountId)
}
