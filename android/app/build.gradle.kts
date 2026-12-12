import java.util.Properties

fun readProperties(file: File) = Properties().apply { file.inputStream().use { load(it) } }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.lmerynda.shoppinglist"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        // The web client id in src/lib/googleClient.ts: Google issues the app's ID tokens for it, and the server checks that.
        buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"273541253296-v0kfe87qt3iiovdkjl330oh4pj4ed6n6.apps.googleusercontent.com\"")
        // Better scan (Claude on the server, POST /api/scan) stays off in both apps until the server has a Claude key.
        buildConfigField("boolean", "BETTER_SCAN", "false")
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
            // The local stack has /api/test/login: the dev app offers it beside Google (the emulator has no Google account).
            buildConfigField("boolean", "TEST_SIGN_IN", "true")
            // The text recognition model is in the APK (see dependencies), not fetched by Play services.
            buildConfigField("boolean", "TEXT_MODEL_BUNDLED", "true")
        }
        create("official") {
            dimension = "channel"
            resValue("string", "app_name", "Groceries")
            buildConfigField("String", "API_URL", "\"https://api.groceries.lmerynda.com\"")
            buildConfigField("boolean", "TEST_SIGN_IN", "false")
            buildConfigField("boolean", "TEXT_MODEL_BUNDLED", "false")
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
        resValues = true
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
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.1")
    // Scan a list from a photo: ML Kit text recognition, on the device and offline. The official app takes the model
    // from Play services (a small APK; Play services fetches it once). The dev app bundles the same model: the emulator
    // image has no Play Store, and Play services fetches models only through it ("Unable to bind to Phonesky").
    "officialImplementation"("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    "devImplementation"("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is a stub on the JVM; unit tests need the real one.
    testImplementation("org.json:json:20260814")
}
