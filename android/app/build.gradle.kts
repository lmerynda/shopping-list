import java.util.Properties

fun readProperties(file: File) = Properties().apply { file.inputStream().use { load(it) } }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.lmerynda.shoppinglist"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.lmerynda.shoppinglist"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    // Two apps that install side by side (android/README.md, "Dev and official"):
    // Groceries Dev is where work happens; Groceries is the official app, rolled forward once a work stream is approved.
    flavorDimensions += "channel"
    productFlavors {
        create("dev") {
            dimension = "channel"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            resValue("string", "app_name", "Groceries Dev")
            // Local stack only, reached through `adb reverse tcp:4000 tcp:4000`.
            buildConfigField("String", "API_URL", "\"http://127.0.0.1:4000\"")
        }
        create("official") {
            dimension = "channel"
            resValue("string", "app_name", "Groceries")
            buildConfigField("String", "API_URL", "\"https://api.groceries.lmerynda.com\"")
        }
    }
    // The official app's release key lives outside the repo; local.properties names its properties file
    // (`release.signing=…`, android/README.md, "Dev and official"). Without it, officialRelease builds unsigned.
    val releaseSigning = rootProject.file("local.properties").takeIf { it.exists() }?.let(::readProperties)
        ?.getProperty("release.signing")?.let { path -> readProperties(file(path)) }
    if (releaseSigning != null) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
        buildTypes { getByName("release") { signingConfig = signingConfigs.getByName("release") } }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

// Dev is a debug build (debuggable, so the e2e can read its database); official is a release build. The other two
// combinations are never wanted.
androidComponents {
    beforeVariants { variant ->
        variant.enable = (variant.flavorName == "dev") == (variant.buildType == "debug")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.10.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is a stub on the JVM; unit tests need the real one.
    testImplementation("org.json:json:20240303")
}
