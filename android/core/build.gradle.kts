import java.util.Properties

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val keys = Properties().apply {
    val f = rootProject.file("keys.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun cfg(name: String, def: String = ""): String =
    (System.getenv(name) ?: keys.getProperty(name) ?: def).replace("\"", "")

android {
    namespace = "ir.abrak.core"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        buildConfigField("String", "DISCOVERY_PUBKEY", "\"${cfg("ABRAK_DISCOVERY_PUBKEY")}\"")
        buildConfigField("String", "UPDATE_PUBKEY", "\"${cfg("ABRAK_UPDATE_PUBKEY")}\"")
        buildConfigField("String", "DISCOVERY_URLS", "\"${cfg("ABRAK_DISCOVERY_URLS",
            "https://raw.githubusercontent.com/taghvamohammad-art/abrak-config/main/discovery.json," +
            "https://cdn.jsdelivr.net/gh/taghvamohammad-art/abrak-config@main/discovery.json")}\"")
        buildConfigField("String", "UPDATE_INDEX_URL", "\"${cfg("ABRAK_UPDATE_INDEX_URL",
            "https://raw.githubusercontent.com/taghvamohammad-art/abrak-config/main/updates/index.json")}\"")
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
}
