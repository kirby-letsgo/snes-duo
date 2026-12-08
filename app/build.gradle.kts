import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ScreenScraper developer credentials (spec §8): local.properties (screenscraper.devid / screenscraper.devpassword,
// gitignored), else the env vars SCREENSCRAPER_DEVID / SCREENSCRAPER_DEVPASSWORD. CI sets neither: the repo is public
// and so are its artifacts. Empty values hide ScreenScraper in the app; builds and tests don't need them.
// -PnoScreenScraper forces them empty, since local.properties would otherwise win. Never printed.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

fun screenScraperSecret(property: String, env: String): String = if (project.hasProperty("noScreenScraper")) {
    ""
} else {
    (localProperties.getProperty(property) ?: providers.environmentVariable(env).orNull).orEmpty().trim()
}

fun javaString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// The app's version (Plan 8). release.yml passes -Psnesduo.versionName / -Psnesduo.versionCode from the tag
// (scripts/release-version.sh); every other build uses these defaults, and debug builds add "-dev".
val appVersionName: String = providers.gradleProperty("snesduo.versionName").getOrElse("0.1.0")
val appVersionCode: Int = providers.gradleProperty("snesduo.versionCode").map(String::toInt).getOrElse(1)

// Release signing (Plan 8): keystore.properties at the repo root (gitignored) for local release builds, else the
// SIGNING_* env vars release.yml sets. Without all four values and the file, the release APK is built unsigned
// (app-release-unsigned.apk): CI's smoke build and forks have no key. Never printed.
val keystoreProperties = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

fun releaseSigningValue(property: String, env: String): String? =
    (keystoreProperties.getProperty(property) ?: providers.environmentVariable(env).orNull)?.trim()?.ifEmpty { null }

val releaseStoreFile: File? = releaseSigningValue("storeFile", "SIGNING_KEYSTORE_FILE")?.let { rootProject.file(it) }
val releaseStorePassword: String? = releaseSigningValue("storePassword", "SIGNING_STORE_PASSWORD")
val releaseKeyAlias: String? = releaseSigningValue("keyAlias", "SIGNING_KEY_ALIAS")
val releaseKeyPassword: String? = releaseSigningValue("keyPassword", "SIGNING_KEY_PASSWORD")
val hasReleaseSigning: Boolean = releaseStoreFile?.isFile == true &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.kirbyletsgo.snesduo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kirbyletsgo.snesduo"
        minSdk = 30
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["appLabel"] = "SNES Duo"
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField(
            "String",
            "SS_DEV_ID",
            javaString(screenScraperSecret("screenscraper.devid", "SCREENSCRAPER_DEVID"))
        )
        buildConfigField(
            "String",
            "SS_DEV_PASSWORD",
            javaString(screenScraperSecret("screenscraper.devpassword", "SCREENSCRAPER_DEVPASSWORD"))
        )
        buildConfigField("String", "SS_SOFTNAME", "\"SNESDuo\"")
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
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("sharedDebug")?.let { signingConfig = it }
            versionNameSuffix = "-dev"
            // Installs beside the release (Plan 8): com.kirbyletsgo.snesduo.debug, "SNES Duo (debug)".
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "SNES Duo (debug)"
        }
        release {
            // R8 (Plan 8). The JNI keep rules live with the native code, in engine/consumer-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Unsigned without the release key (CI's smoke build, forks): app-release-unsigned.apk.
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Robolectric tests start activities from the merged manifest.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Re-record screenshot references with -PrecordScreenshots.
            test.systemProperty("snesduo.recordScreenshots", project.findProperty("recordScreenshots") != null)
            // A file tree, not inputs.dir: the folder may not exist yet before the first recording.
            test.inputs.files(fileTree("src/test/screenshots")).withPropertyName("screenshots")
            // BundledPacksTest reads the repo's packs/ folder.
            test.inputs.files(fileTree("../packs")).withPropertyName("bundledPacks")
            // LicenseAssetsTest compares the bundled license texts with their sources, and reads NOTICE.
            test.inputs.files(
                rootProject.files(
                    "LICENSE", "NOTICE", "engine/bsnes/LICENSE.txt", "engine/bsnes/bsnes/gb/LICENSE",
                    "engine/bsnes/bsnes/target-libretro/libretro.h", "engine/bsnes/bsnes/lzma/7z.h",
                    "engine/bsnes/bsnes/sfc/dsp/SPC_DSP.cpp", "engine/bsnes/bsnes/filter/snes_ntsc/snes_ntsc_impl.h",
                    "engine/third_party/lua/src/lua.h", "engine/third_party/lz4/LICENSE",
                    "engine/third_party/rcheevos/LICENSE"
                )
            ).withPropertyName("licenseSources")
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
    // RetroAchievements' server calls and badges (spec §3, §7); Plan 7 adds the same version to :library.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20231013")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

/**
 * Zips each bundled pack (`packs/<id>/`, without `sample-snapshot.json`, hidden files or hidden folders) into
 * `<outputDir>/packs/<id>.zip`, which the variant serves as `assets/packs/`. Entries are sorted, carry a fixed time
 * and are STORED (not deflated), so the bytes don't depend on the JDK's zlib: the same sources always give the same
 * zip. (The APK compresses assets itself.)
 */
abstract class ZipPacksTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun zipPacks() {
        val out = outputDir.get().asFile.resolve("packs")
        out.deleteRecursively()
        out.mkdirs()
        val fixedTime = GregorianCalendar(1980, Calendar.FEBRUARY, 1, 0, 0, 0).timeInMillis
        val packs = packsDir.get().asFile.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty()
        for (pack in packs.sortedBy { it.name }) {
            val files = pack.walkTopDown()
                .onEnter { it == pack || !it.name.startsWith(".") } // skip hidden folders (.git, .idea, ...)
                .filter { it.isFile && it.name != "sample-snapshot.json" && !it.name.startsWith(".") }
                .sortedBy { it.relativeTo(pack).invariantSeparatorsPath }
                .toList()
            ZipOutputStream(out.resolve("${pack.name}.zip").outputStream()).use { zip ->
                for (file in files) {
                    val bytes = file.readBytes()
                    val entry = ZipEntry(file.relativeTo(pack).invariantSeparatorsPath).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        compressedSize = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                        time = fixedTime
                    }
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val zipPacks = tasks.register<ZipPacksTask>("zip${name}BundledPacks") {
            packsDir.set(rootProject.layout.projectDirectory.dir("packs"))
        }
        // AGP sets the task's outputDir and adds it to this variant's assets.
        variant.sources.assets?.addGeneratedSourceDirectory(zipPacks, ZipPacksTask::outputDir)
    }
}
