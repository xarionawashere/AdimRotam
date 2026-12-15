plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val stableDebugKeystorePath = providers.gradleProperty("adimRotamDebugKeystorePath").orNull
val stableDebugStorePassword = providers.gradleProperty("adimRotamDebugStorePassword").orNull
val stableDebugKeyAlias = providers.gradleProperty("adimRotamDebugKeyAlias").orNull
val stableDebugKeyPassword = providers.gradleProperty("adimRotamDebugKeyPassword").orNull
val useStableDebugSigning = listOf(
    stableDebugKeystorePath,
    stableDebugStorePassword,
    stableDebugKeyAlias,
    stableDebugKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.xarionawashere.adimrotam"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.xarionawashere.adimrotam"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (useStableDebugSigning) {
            create("stableDebug") {
                storeFile = file(stableDebugKeystorePath!!)
                storePassword = stableDebugStorePassword!!
                keyAlias = stableDebugKeyAlias!!
                keyPassword = stableDebugKeyPassword!!
            }
        }
    }

    buildTypes {
        debug {
            // Use one persisted key across CI runs when repository secrets are configured.
            if (useStableDebugSigning) {
                signingConfig = signingConfigs.getByName("stableDebug")
            }
        }
        release {
            if (!useStableDebugSigning) {
                throw GradleException("Release APK requires the configured persistent AdimRotam signing key.")
            }
            signingConfig = signingConfigs.getByName("stableDebug")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    implementation(platform("androidx.compose:compose-bom:2026.06.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.runtime:runtime-saveable")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
