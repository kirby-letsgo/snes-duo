plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.kirbyletsgo.snesduo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kirbyletsgo.snesduo"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }

    // One debug key for local and CI builds, so a newer debug APK installs over an older one without wiping saves.
    // The keystore is gitignored; CI writes it from the DEBUG_KEYSTORE_B64 secret. Without it, the per-machine key is used.
    val sharedDebugKeystore = rootProject.file("app/debug-shared.keystore")
    signingConfigs {
        if (sharedDebugKeystore.exists()) {
            create("sharedDebug") {
                storeFile = sharedDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug { signingConfigs.findByName("sharedDebug")?.let { signingConfig = it } }
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Robolectric tests start activities from the merged manifest.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Re-record screenshot references with -PrecordScreenshots.
            test.systemProperty("snesduo.recordScreenshots", project.findProperty("recordScreenshots") != null)
            // A file tree, not inputs.dir: the folder may not exist yet before the first recording.
            test.inputs.files(fileTree("src/test/screenshots")).withPropertyName("screenshots")
        }
    }
    // The instrumented NativePackScriptHost test reads the demo pack from its test APK's assets.
    sourceSets { getByName("androidTest").assets.srcDir("../companion/src/test/fixtures") }
}

dependencies {
    implementation(project(":engine"))
    implementation(project(":library"))
    implementation(project(":companion"))

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20231013")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
