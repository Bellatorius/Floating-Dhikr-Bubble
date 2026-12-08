plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.dhikr.bubble"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dhikr.bubble"
        minSdk = 26
        targetSdk = 35
        versionCode = ciRun
        versionName = "1.0.$ciRun"
        // Address of the poke server (server/). Empty = accounts and pokes are turned off.
        val pokeServer = (System.getenv("POKE_SERVER") ?: project.findProperty("pokeServer") as String? ?: "").trim()
        buildConfigField("String", "POKE_SERVER", "\"$pokeServer\"")
        // Friend QR codes hold ${pokeServer}/f/CODE; scanning one with the phone camera opens the app.
        val link = Regex("^(https?)://([^/:]+)").find(pokeServer)?.groupValues
        manifestPlaceholders["pokeScheme"] = link?.get(1) ?: "https"
        manifestPlaceholders["pokeHost"] = link?.get(2) ?: "poke.invalid"
    }

    signingConfigs {
        // A fixed, public signing key so every CI build can be installed
        // over the previous one. It is NOT a secret (like Android's debug key).
        create("shared") {
            storeFile = file("signing.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // Push messages for pokes. Set up at run time from the poke server, so there is no
    // google-services.json and no Google Services Gradle plugin.
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
    // Friend codes as QR: zxing draws them and reads them from the in-app camera scanner.
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
}
