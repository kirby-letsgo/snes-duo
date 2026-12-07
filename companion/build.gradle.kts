plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.kirbyletsgo.snesduo.companion"
    compileSdk = 35

    defaultConfig { minSdk = 30 }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // DemoPackScreenshotTest launches a ComponentActivity from the merged test manifest.
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Re-record screenshot references with -PrecordScreenshots.
            test.systemProperty("snesduo.recordScreenshots", project.findProperty("recordScreenshots") != null)
            test.inputs.dir("src/test/fixtures")
            // BundledPacksTest and BundledPackScreenshotTest read the repo's packs/ folder.
            test.inputs.dir("../packs").withPropertyName("bundledPacks").optional()
            test.inputs.dir("src/test/screenshots").optional()
            test.inputs.files("src/main/assets/companion/default.css")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    // Hosting Compose in a Presentation / plain Activity (no ComponentActivity to provide these).
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")

    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Ported gba-duo code keeps its own formatting/complexity; the baselines list only those files' findings, so new
// code is held to the full rules. Regenerate only when porting more files.
extensions.configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
    baseline.set(file("config/ktlint-baseline.xml"))
}
extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
    baseline = file("config/detekt-baseline.xml")
}
