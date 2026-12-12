package app.firelens.android

import android.app.Application
import app.firelens.di.initKoin
import app.firelens.platform.androidPlatformModule

class FireLensApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initKoin(androidPlatformModule(this))
    }
}
