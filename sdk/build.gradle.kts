plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

android {
    namespace = "io.github.amandhakar.agenttools"
    compileSdk = 35

    defaultConfig {
        // 26 so apps that still support Android 8 can use it.
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.core:core-ktx:1.16.0")

    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is only a stub in unit tests
    testImplementation("org.json:json:20240303")
    // Draws the Agent access screen in unit tests, without a phone.
    testImplementation("org.robolectric:robolectric:4.15.1")
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = "com.github.aman-dhakar-191.AgentBridge"
                artifactId = "sdk"
                version = (findProperty("sdkVersion") as String?) ?: "0.1.0"
            }
        }
    }
}
