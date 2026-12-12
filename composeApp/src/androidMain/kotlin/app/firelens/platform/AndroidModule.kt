package app.firelens.platform

import android.app.Application
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.firelens.core.auth.PlatformAuthorizer
import app.firelens.core.auth.SecureStore
import app.firelens.core.database.AppDatabase
import app.firelens.core.platform.PlatformActions
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.koin.dsl.module

fun androidPlatformModule(application: Application) = module {
    // Created eagerly so it registers lifecycle callbacks before MainActivity is created.
    single(createdAtStart = true) { ActivityTracker(application) }
    single<SecureStore> { AndroidSecureStore(application) }
    single<PlatformAuthorizer> { AndroidGoogleAuthorizer(application, get()) }
    single<PlatformActions> { AndroidPlatformActions(application, get()) }
    single<AppDatabase> {
        Room.databaseBuilder<AppDatabase>(application, application.getDatabasePath("firelens.db").absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
}

fun androidHttpEngine(): HttpClientEngine = OkHttp.create()
