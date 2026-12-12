package app.firelens

import androidx.compose.ui.window.ComposeUIViewController
import app.firelens.di.initKoin
import app.firelens.platform.iosPlatformModule
import org.koin.mp.KoinPlatformTools
import platform.UIKit.UIViewController

private fun ensureKoin() {
    if (KoinPlatformTools.defaultContext().getOrNull() == null) initKoin(iosPlatformModule())
}

@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController {
    ensureKoin()
    return ComposeUIViewController { App() }
}
