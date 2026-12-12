import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

// Release signing key lives outside the repository (~/.firelens), never in version control.
// Its SHA-1 is registered on the Android OAuth client in the firelens-cb786 project.
val releaseKeyProps = File(System.getProperty("user.home"), ".firelens/keystore.properties")
    .takeIf { it.isFile }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "app.firelens.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        // Must match the package name registered on the Android OAuth client (see FIREBASE_SETUP.md).
        applicationId = "app.firelens.mobile"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        val jvm = JavaVersion.toVersion(libs.versions.jvm.get())
        sourceCompatibility = jvm
        targetCompatibility = jvm
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        if (releaseKeyProps != null) {
            create("release") {
                storeFile = File(releaseKeyProps.getProperty("storeFile"))
                storePassword = releaseKeyProps.getProperty("storePassword")
                keyAlias = releaseKeyProps.getProperty("keyAlias")
                keyPassword = releaseKeyProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
}

dependencies {
    implementation(projects.composeApp)
    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.android)
}
