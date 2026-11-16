plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val ciVersion = (System.getenv("ABRAK_VERSION_CODE") ?: "1").toInt()

android {
    namespace = "ir.abrak.kid"
    compileSdk = 35
    defaultConfig {
        applicationId = "ir.abrak.kid"
        minSdk = 26
        targetSdk = 35
        versionCode = ciVersion
        versionName = "0.1.$ciVersion"
        // WebRTC's native code: only the phone ABIs, to keep the app small.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        create("release") {
            // CI decodes the keystore from a secret; locally falls back to debug signing.
            val ks = System.getenv("ABRAK_KEYSTORE_FILE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("ABRAK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ABRAK_KEY_ALIAS")
                keyPassword = System.getenv("ABRAK_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (System.getenv("ABRAK_KEYSTORE_FILE") != null)
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Deterministic, uncompressed-native-libs-free APKs make bsdiff patches smaller.
    packaging { resources.excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*", "kotlin/**", "DebugProbesKt.bin") }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    // In-app camera for the chat: works even while other apps (the phone's
    // camera app included) are blocked or the phone is in full lock.
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    testImplementation("junit:junit:4.13.2")
}
