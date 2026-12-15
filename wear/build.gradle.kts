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
    namespace = "com.xarionawashere.adimrotam.wear"
    compileSdk = 36
    defaultConfig {
        // The Data Layer requires the same application ID on the paired phone and watch.
        applicationId = "com.xarionawashere.adimrotam"
        minSdk = 30
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.1"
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
            // Keep debug installs on the configured persistent signing identity too.
            if (useStableDebugSigning) {
                signingConfig = signingConfigs.getByName("stableDebug")
            }
        }
        release {
            if (!useStableDebugSigning) {
                throw GradleException("Release APK requires the configured persistent AdimRotam signing key.")
            }
            signingConfig = signingConfigs.getByName("stableDebug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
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
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.wear.compose:compose-material3:1.6.2")
    implementation("androidx.wear.compose:compose-foundation:1.6.2")
    implementation("androidx.wear:wear:1.3.0")
    implementation("androidx.health:health-services-client:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
