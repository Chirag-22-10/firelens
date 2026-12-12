package app.firelens.di

import app.firelens.core.auth.SessionManager
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.connection.ConnectionRemovalHook
import app.firelens.core.connection.ConnectionStore
import app.firelens.core.connection.ConnectionTester
import app.firelens.core.data.CacheStore
import app.firelens.core.data.Preferences
import app.firelens.core.database.AppDatabase
import app.firelens.core.network.AccessTokenProvider
import app.firelens.core.network.GoogleApiClient
import app.firelens.core.network.SecureLogger
import app.firelens.core.platform.PlatformActions
import app.firelens.core.network.createHttpClient
import app.firelens.feature.projects.FirebaseManagementApi
import app.firelens.feature.projects.ProjectRepository
import app.firelens.feature.remoteconfig.RemoteConfigApi
import app.firelens.feature.remoteconfig.RemoteConfigRepository
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module

/** Application-lifetime coroutine scope for state holders that outlive a single screen. */
class AppScope(val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default))

val coreModule = module {
    single { AppScope() }
    single<HttpClient> { createHttpClient() }
    single { get<AppDatabase>().kvDao() }
    single { get<AppDatabase>().cacheDao() }
    single { get<AppDatabase>().rcBackupDao() }
    single { get<AppDatabase>().alertDao() }
    single { Preferences(get()) }
    single { CacheStore(get()) }
    single { ConnectionStore(get()) }
    single { ConnectionTester(get()) }
    single { SessionManager(authorizer = get(), secureStore = get(), http = get()) }
    single {
        val db = get<AppDatabase>()
        val prefs = get<Preferences>()
        ConnectionManager(
            store = get(),
            session = get(),
            removalHooks = listOf(
                // Removing a connection deletes everything cached under it; credentials live only in SecureStore.
                ConnectionRemovalHook { id -> db.cacheDao().clearAccount(id) },
                ConnectionRemovalHook { id -> db.alertDao().clearAccount(id) },
                ConnectionRemovalHook { id -> db.rcBackupDao().clearAccount(id) },
                ConnectionRemovalHook { id -> prefs.clearAccount(id) },
            ),
        ).also { it.restore() }
    }
    single<AccessTokenProvider> { get<ConnectionManager>() }
    single { SecureLogger(enabled = get<PlatformActions>().isDebugBuild) }
    single { GoogleApiClient(get(), get(), get()) }
}

val dataModule = module {
    single { FirebaseManagementApi(get()) }
    single { ProjectRepository(get(), get(), get(), get(), get<AppScope>().scope) }
    single { RemoteConfigApi(get()) }
    single { RemoteConfigRepository(get(), get(), get(), get()) }
}

fun initKoin(platformModule: Module, extra: List<Module> = emptyList()): KoinApplication = startKoin {
    modules(listOf(platformModule, coreModule, dataModule) + featureModules + extra)
}
