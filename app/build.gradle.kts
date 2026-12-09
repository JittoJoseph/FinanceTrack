import java.util.Properties
import org.gradle.api.tasks.PathSensitivity

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.pennywiseai.tracker"
    compileSdk = 37
    
    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        // FinanceTrack fork: own id, so it installs beside upstream PennyWise.
        applicationId = "dev.jitto.financetrack"
        minSdk = 26
        targetSdk = 36
        versionCode = 120
        versionName = "2.26.10"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        
        // Load RSA public key from local.properties
        val localPropertiesFile = rootProject.file("local.properties")
        if (localPropertiesFile.exists()) {
            val localProperties = Properties()
            localProperties.load(localPropertiesFile.inputStream())

            val rsaPublicKey = localProperties.getProperty("RSA_PUBLIC_KEY", "")
            buildConfigField("String", "RSA_PUBLIC_KEY", "\"$rsaPublicKey\"")
            // Cloudflare Worker that frees a license key's activation so it
            // can move to a new phone. Empty = "Move to this device" hidden.
            val licenseMoveUrl = localProperties.getProperty("LICENSE_MOVE_URL", "")
            buildConfigField("String", "LICENSE_MOVE_URL", "\"$licenseMoveUrl\"")
        } else {
            // Fallback empty key for CI/CD builds
            buildConfigField("String", "RSA_PUBLIC_KEY", "\"\"")
            buildConfigField("String", "LICENSE_MOVE_URL", "\"\"")
        }
        // Kept for code that branched on the old F-Droid flavor (support nudges); always off.
        buildConfigField("boolean", "IS_FDROID_BUILD", "false")
        // Where the updater looks for new versions: GitHub releases of this repository.
        buildConfigField("String", "UPDATE_REPO", "\"JittoJoseph/FinanceTrack\"")
        ndk {
            abiFilters += setOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        // The release key: from local.properties on a dev machine, or from environment
        // variables of the same names on CI (the release workflow fills them from secrets).
        run {
            val localProperties = Properties()
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { localProperties.load(it) }
            fun setting(name: String): String = localProperties.getProperty(name)?.takeIf { it.isNotEmpty() }
                ?: System.getenv(name).orEmpty()
            val keystorePath = setting("RELEASE_STORE_FILE")
            if (keystorePath.isNotEmpty()) {
                create("release") {
                    storeFile = file(keystorePath)
                    storePassword = setting("RELEASE_STORE_PASSWORD")
                    keyAlias = setting("RELEASE_KEY_ALIAS")
                    keyPassword = setting("RELEASE_KEY_PASSWORD")
                }
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // en-XA / ar-XB pseudo-locales: untranslated (hardcoded) text stands
            // out as plain English, and RTL layout bugs show up without a translation.
            isPseudoLocalesEnabled = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            
            // Release signing whenever a keystore is configured in local.properties
            val releaseSigningConfig = signingConfigs.findByName("release")
            if (releaseSigningConfig != null && releaseSigningConfig.storeFile != null) {
                signingConfig = releaseSigningConfig
            }
            
            // Include debug symbols for native crashes
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
    }
    // Lists every values-<lang>/ folder as a supported locale, so Android 13+
    // shows PennyWise under System settings → App languages.
    androidResources {
        generateLocaleConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        // No NDK here to strip these few prebuilt .so files; package them as they come.
        jniLibs.keepDebugSymbols += "**/*.so"
        resources {
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/NOTICE.md",
            )
        }
    }
    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Allow JVM unit tests to exercise code that touches android.util.Log
            // and other Android framework stubs without Robolectric.
            isReturnDefaultValues = true
            // Test classes in parallel JVMs: half the cores, so the build keeps some.
            all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1) }
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // M3 Expressive (motionScheme, button shapes, LoadingIndicator, emphasized
        // type) is still @Experimental; the whole app is built on it.
        optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
        // flatMapLatest, debounce and stream (de)serialisation: used throughout, all settled.
        optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
        optIn.add("kotlinx.coroutines.FlowPreview")
        optIn.add("kotlinx.serialization.ExperimentalSerializationApi")
    }
}

// A single profile for both flavors. Generation runs only when asked for,
// never as part of assemble.
baselineProfile {
    mergeIntoMain = true
}

// The plugin's two profileable variants (benchmarkRelease measures, nonMinifiedRelease
// generates) install beside any real build, and they alone carry the benchmark seed.
// release has no isProfileable and no src/benchmarkSeed.
val benchmarkBuildTypes = listOf("benchmarkRelease", "nonMinifiedRelease")
android.sourceSets {
    benchmarkBuildTypes.forEach { maybeCreate(it).kotlin.directories.add("src/benchmarkSeed/java") }
}
androidComponents.onVariants { variant ->
    if (variant.buildType in benchmarkBuildTypes) {
        variant.applicationId.set("com.pennywiseai.tracker.benchmark")
        variant.sources.manifests.addStaticManifestFile("src/benchmarkSeed/AndroidManifest.xml")
    }
}

// Configure Room schema export
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Copy changelog from fastlane to generated assets for What's New dialog
val generatedAssetsDir = layout.buildDirectory.dir("generated/assets/changelog")

tasks.register<Copy>("copyChangelog") {
    val versionCode = android.defaultConfig.versionCode
    val changelogDir = rootProject.file("fastlane/metadata/android/en-US/changelogs")
    val changelogFile = file("$changelogDir/$versionCode.txt")
    val defaultFile = file("$changelogDir/default.txt")

    from(if (changelogFile.exists()) changelogFile else defaultFile)
    into(generatedAssetsDir)
    rename { "whats_new.txt" }
}

android.sourceSets["main"].assets.directories.add(generatedAssetsDir.get().asFile.path)

tasks.matching { it.name.startsWith("merge") && it.name.contains("Assets") }.configureEach {
    dependsOn("copyChangelog")
}

// Lint tasks also need to depend on copyChangelog since they analyze generated assets
tasks.matching { it.name.contains("lint") || it.name.contains("Lint") }.configureEach {
    dependsOn("copyChangelog")
}

dependencies {
    // Local modules
    implementation(project(":parser-core"))
    baselineProfile(project(":baselineprofile"))

    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    
    // Material Icons Extended
    implementation(libs.androidx.compose.material.icons.extended)
    
    // Splash Screen API
    implementation(libs.androidx.core.splashscreen)
    
    // Lifecycle and ViewModel
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Navigation
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    
    // Kotlin Serialization
    implementation(libs.kotlinx.serialization.json)

    // Ktor for HTTP requests
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    // AI access: WebSocket line to the relay (ADR 0002)
    implementation(libs.ktor.client.okhttp) // platform TLS; CIO rejects Cloudflare certs
    implementation(libs.ktor.client.websockets)
    
    // DataStore
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)

    // Biometric Authentication
    implementation(libs.androidx.biometric)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    
    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.framework) // AndroidSQLiteDriver (system SQLite)
    ksp(libs.androidx.room.compiler)
    
    // WorkManager
    implementation(libs.androidx.work.runtime.ktx)
    
    // Hilt WorkManager integration
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Glance Widget
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.work.testing)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.mockk.android)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    debugImplementation(libs.leakcanary.android)
    
    // Coil for image loading
    implementation(libs.coil.compose)
    // On-device QR for split-bill UPI requests (#346): pure-Java encoder, no Play services, no network.
    implementation(libs.zxing.core)

    // Haze blur effects
    implementation(libs.haze)
    implementation(libs.haze.blur)

    // Compose Charts
    implementation(libs.compose.charts)

    // OpenCSV for CSV export
    implementation(libs.opencsv)

    // PDFBox Android for PDF statement parsing
    implementation(libs.pdfbox.android)

    testImplementation(kotlin("test"))
}

android.sourceSets["androidTest"].assets.directories.add("$projectDir/schemas")
// androidx.test asks for concurrent-futures 1.2.0, but AGP holds test classpaths to
// the app's runtime version (1.1.0, via Glance), so no androidTest resolves without
// this. Test-only: the app stays on 1.1.0.
// ponytail: hard-coded versions, drop this once Glance moves the app to 1.2.0.
configurations.matching { "AndroidTest" in it.name }.configureEach {
    resolutionStrategy.force(
        "androidx.concurrent:concurrent-futures:1.1.0",
        "androidx.concurrent:concurrent-futures-ktx:1.1.0",
    )
}
// StringPlaceholderParityTest reads res/ straight off disk, which Gradle can't
// infer. Without this the test task stays UP-TO-DATE when only translations
// change — i.e. for exactly the pull requests it exists to check.
tasks.withType<Test>().configureEach {
    inputs.dir(layout.projectDirectory.dir("src/main/res"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("androidResourcesForParityTest")
}
