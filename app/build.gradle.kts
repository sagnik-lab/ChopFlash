plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chopflash.app"
    compileSdk = 35

    compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

    kotlinOptions {
    jvmTarget = "17"
}

    defaultConfig {
        applicationId = "com.chopflash.app"
        minSdk = 23
        targetSdk = 29
        versionCode = 1
        versionName = "1.0"

        ndk {
            abiFilters += listOf("armeabi-v7a" , "arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            val storePath = System.getenv("CHOPFLASH_KEYSTORE_FILE")
            val storePass = System.getenv("CHOPFLASH_KEYSTORE_PASSWORD")
            val keyAliasValue = System.getenv("CHOPFLASH_KEY_ALIAS")
            val keyPass = System.getenv("CHOPFLASH_KEY_PASSWORD")

            if (!storePath.isNullOrBlank()) {
                storeFile = file(storePath)
            }
            if (!storePass.isNullOrBlank()) storePassword = storePass
            if (!keyAliasValue.isNullOrBlank()) keyAlias = keyAliasValue
            if (!keyPass.isNullOrBlank()) keyPassword = keyPass
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
