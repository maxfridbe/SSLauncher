plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val sharedKeystore = findProperty("appKeystoreFile") as String?

android {
    namespace = "com.vibecoding.aeezolauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vibecoding.frame159klauncher"
        minSdk = 21
        targetSdk = 23

        versionCode = (findProperty("appVersionCode") as String?)?.toInt() ?: 1
        versionName = findProperty("appVersionName") as String? ?: "1.0.0"
    }

    if (sharedKeystore != null) {
        signingConfigs.create("shared") {
            storeFile = file(sharedKeystore)
            storePassword = findProperty("appKeystorePassword") as String?
            keyAlias = findProperty("appKeyAlias") as String? ?: "androidbase"
            keyPassword = findProperty("appKeyPassword") as String?
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (sharedKeystore != null) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
        debug {
            if (sharedKeystore != null) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
