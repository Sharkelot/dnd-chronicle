plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

android {
    namespace = "com.scribegoblin"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.scribegoblin"
        minSdk = 28
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.1-beta"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // MediaPipe LLM Inference ships arm64 only; also keeps the APK small.
        // Emulator testing: -Pabis=arm64-v8a,x86_64 (Vosk has x86_64 libs; local notes stay arm64-only).
        ndk { abiFilters += (providers.gradleProperty("abis").orNull ?: "arm64-v8a").split(",") }
    }
    // Release signing comes from ~/.gradle/gradle.properties (never committed). Falls back to debug signing.
    signingConfigs {
        create("release") {
            val store = providers.gradleProperty("CHRONICLE_STORE_FILE").orNull
            if (store != null) {
                storeFile = file(store)
                storePassword = providers.gradleProperty("CHRONICLE_STORE_PASSWORD").orNull
                keyAlias = providers.gradleProperty("CHRONICLE_KEY_ALIAS").orNull
                keyPassword = providers.gradleProperty("CHRONICLE_KEY_PASSWORD").orNull
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (providers.gradleProperty("CHRONICLE_STORE_FILE").isPresent)
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets.getByName("androidTest").assets.srcDirs("$projectDir/schemas")
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // Adaptive top-level navigation (bar on compact, rail on medium/expanded); version from the Compose BOM.
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // On-device pipeline (no NDK build needed): Vosk STT + MediaPipe LLM Inference. Models are downloaded at runtime.
    implementation("com.alphacephei:vosk-android:0.3.47")
    implementation("com.google.mediapipe:tasks-genai:0.10.20")
    testImplementation("junit:junit:4.13.2")
    // Only for the on-device Vosk check (VoskOnDeviceTest); not shipped in the app.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
