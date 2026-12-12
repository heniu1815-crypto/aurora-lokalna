plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing: CI decodes the keystore from repository secrets and sets these variables (see README).
// Without them, release builds are unsigned; they cannot be installed or distributed by mistake.
val keystore = providers.environmentVariable("NANOCHAT_KEYSTORE").orNull?.let { file(it) }

android {
    namespace = "dev.nanochat"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.aurora.local"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 45
        versionName = "0.20.5-ram-recheck"
        // The release targets Pixel / Android ARM64. Do not pack three unused OCR runtimes.
        ndk { abiFilters.add("arm64-v8a") }

    }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = keystore
            storePassword = providers.environmentVariable("NANOCHAT_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("NANOCHAT_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("NANOCHAT_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // Aurora's interface is Polish. Keep its default resources and English/Polish SDK strings.
    androidResources { localeFilters.addAll(listOf("pl", "en")) }
    packaging {
        jniLibs {
            // The fast local image engine is a JNI library for Android arm64.
            useLegacyPackaging = true
            keepDebugSymbols += "**/libaurora_mnn.so"
        }
    }
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

dependencies {
    implementation("androidx.javascriptengine:javascriptengine:1.2.0-alpha01")
    implementation("com.squareup.okhttp3:okhttp:5.5.1") // Verified DNS address binding for the public reader.
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.1")
    implementation("com.google.mlkit:text-recognition:16.0.1") // Bundled Latin OCR (Polish, available offline).
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")

    testImplementation("junit:junit:4.13.2")
    // Android's mockable jar has throwing JSON stubs outside Robolectric.
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.75.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.75.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.withType<Test>().configureEach {
    systemProperty("roborazzi.test.record", "true")
    maxHeapSize = "1g"
}
