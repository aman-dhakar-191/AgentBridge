plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// CI passes these from the git tag (v1.2.3 -> 1.2.3, versionCode = major*1000000 + minor*1000 + patch).
val appVersionName = (findProperty("versionName") as String?) ?: "0.1.0"
val appVersionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1

android {
    namespace = "io.github.amandhakar.agentbridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.amandhakar.agentbridge"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        // cloudflared is built for 64-bit ARM phones only (scripts/build-cloudflared.sh).
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // CI sets KEYSTORE_FILE (+ password/alias) from repository secrets. Without them the build
        // falls back to the experimental keystore committed in keystore/ (see README).
        val envKeystore = System.getenv("KEYSTORE_FILE")
        val fallback = rootProject.file("keystore/experimental.jks")
        if (envKeystore != null) {
            create("release") {
                storeFile = file(envKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        } else if (fallback.exists()) {
            create("release") {
                storeFile = fallback
                storePassword = "experimental"
                keyAlias = "experimental"
                keyPassword = "experimental"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // cloudflared ships as lib/arm64-v8a/libcloudflared.so so Android installs it as an executable file
    // in the app's native library folder (the only app folder Android lets an app run programs from).
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":sdk"))

    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    // Opens every screen in unit tests, without a phone.
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
