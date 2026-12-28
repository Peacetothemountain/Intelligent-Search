import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.hilt)
  alias(libs.plugins.room)
  alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.pixel.intelligentsearch"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "com.pixel.intelligentsearch"
        minSdk = 31
        targetSdk = 37
        versionCode = 151
        versionName = "9.9.7"
    }

    // The app is written in English only. Without this, every library's translations (about 80 languages)
    // ship in resources.arsc although no screen of the app is translated.
    androidResources {
        localeFilters += "en"
    }

    signingConfigs {
        create("release") {
            val localProperties = Properties()
            val localPropertiesFile = rootProject.file("local.properties")
            if (localPropertiesFile.exists()) {
                localPropertiesFile.inputStream().use { localProperties.load(it) }
            }
            val customStore = (localProperties.getProperty("RELEASE_STORE_FILE") ?: System.getenv("RELEASE_STORE_FILE"))
                ?.takeIf { it.isNotBlank() }
            val targetStore = when {
                customStore != null && file(customStore).isFile -> file(customStore)
                customStore != null && rootProject.file(customStore).isFile -> rootProject.file(customStore)
                rootProject.file("release.keystore").isFile -> rootProject.file("release.keystore")
                else -> null
            }
            val storePass = localProperties.getProperty("RELEASE_STORE_PASSWORD") ?: System.getenv("RELEASE_STORE_PASSWORD")
            val keyAliasProp = localProperties.getProperty("RELEASE_KEY_ALIAS") ?: System.getenv("RELEASE_KEY_ALIAS")
            val keyPass = localProperties.getProperty("RELEASE_KEY_PASSWORD") ?: System.getenv("RELEASE_KEY_PASSWORD")

            if (targetStore != null && targetStore.exists() && !storePass.isNullOrBlank() && !keyAliasProp.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                storeFile = targetStore
                storePassword = storePass
                keyAlias = keyAliasProp
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Ignore broad consumer keep rules from transitive libraries whose reflective XML views,
            // unused Startup initializers, AppSearch/AppCompat/Fragment/Biometric shims aren't
            // used by this Compose-only minSdk=31 app (ProfileInstallerInitializer is kept explicitly
            // in proguard-rules.pro; androidx.appfunctions and androidx.window rules remain intact so
            // FoldingFeature / WindowLayoutComponent extensions survive R8 in release builds).
            optimization.keepRules {
                ignoreFrom(
                    "androidx.startup:startup-runtime",
                    "androidx.lifecycle:lifecycle-process",
                    "androidx.appsearch:appsearch",
                    "androidx.versionedparcelable:versionedparcelable",
                    "androidx.fragment:fragment",
                    "androidx.biometric:biometric",
                    "androidx.appcompat:appcompat",
                    "androidx.vectordrawable:vectordrawable-animated",
                )
            }
            val relConfig = signingConfigs.getByName("release")
            // Strict security: Never silently sign release APKs with debug keys
            signingConfig = if (relConfig.storeFile != null && relConfig.storeFile!!.exists()) relConfig else null
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(17))
        }
    }
    // CI fails on any lint warning with zero baseline (warningsAsErrors = true). Library-update notices are left
    // to dependency review rather than breaking builds.
    lint {
      lintConfig = file("lint.xml")
      warningsAsErrors = true
      abortOnError = true
      disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    testOptions {
      unitTests {
        // Screenshot tests record goldens with -Proborazzi.record (or =true) and compare against them otherwise,
        // =false included: any value but true used to switch the comparison off without recording either.
        val recordScreenshots = project.findProperty("roborazzi.record")?.toString()?.let { it.isEmpty() || it.toBoolean() } ?: false
        all { test ->
          test.systemProperty("roborazzi.test.record", recordScreenshots.toString())
          // Always compared, so recording only rewrites the goldens that really changed. Each one it rewrites fails that
          // run; run again to confirm.
          test.systemProperty("roborazzi.test.verify", "true")
          // Robolectric has no window blur; screens are drawn as on a phone that has it on (see CrossWindowBlur.kt).
          test.systemProperty("intelligentsearch.test.crossWindowBlur", "true")
          // Goldens are recorded on Windows and match on CI's Linux runners; -PskipScreenshots leaves them out of a run
          // and skips registering goldens as task inputs so golden image edits don't bust non-screenshot test caching.
          if (project.hasProperty("skipScreenshots")) {
            test.exclude("**/screenshots/**")
          } else {
            // Goldens are inputs: replacing an image must re-run the comparison instead of reusing a cached result.
            test.inputs.files(project.fileTree("src/test/screenshots")).withPropertyName("screenshotGoldens")
          }
          // The layout audit renders every screen at many device sizes and text sizes; it runs only on request
          // (-PlayoutAudit) and writes its report and captures to build/layout-audit.
          if (!project.hasProperty("layoutAudit")) test.exclude("**/ResponsiveLayoutAuditTest*")
          // Gradle's default 512 MB isn't enough for this many Robolectric and screenshot tests in one worker.
          test.maxHeapSize = "2g"
          // Robolectric runs each test on one thread, so the tests spread over up to three JVMs side by side (CI's four
          // cores: about a third of the time of one). The layout audit appends to one shared report, so it keeps to one.
          test.maxParallelForks =
            if (project.hasProperty("layoutAudit")) 1 else (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
          // Widget doodles follow the date; an ordinary day keeps screenshots from changing on holidays.
          test.systemProperty("intelligentsearch.doodleDate", "2026-03-03")
          // The matte shells' film grain doesn't compress; goldens leave it out except the one that pins it.
          test.systemProperty("intelligentsearch.matteGrain", "off")
          test.systemProperty("layoutAudit", if (project.hasProperty("layoutAudit")) "true" else "false")
          test.systemProperty("layoutAuditDir", layout.buildDirectory.dir("layout-audit").get().asFile.path)
          // The audit appends each screen's findings to one report, so a run starts from an empty one; without this,
          // an earlier run's findings would stay in the report after they were fixed.
          if (project.hasProperty("layoutAudit")) {
            val auditDir = layout.buildDirectory.dir("layout-audit").get().asFile
            test.doFirst { auditDir.deleteRecursively() }
          }
        }
        isReturnDefaultValues = true
        // Robolectric tests load the merged manifest and resources.
        isIncludeAndroidResources = true
      }
    }

    packaging {
      resources {
        excludes += listOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/LICENSE*",
            "/META-INF/NOTICE*",
            "/META-INF/**/LICENSE*",
            "/META-INF/**/NOTICE*",
            "/META-INF/INDEX.LIST",
            "/META-INF/*.version",
            "/META-INF/DEPENDENCIES",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
            "**/*.kotlin_builtins",
            "**/*.kotlin_metadata"
        )
      }
      jniLibs {
        useLegacyPackaging = false
      }
    }
}

androidComponents {
    finalizeDsl { ext ->
        // androidx.baselineprofile copies release's manifest path onto nonMinifiedRelease during its
        // finalizeDsl callback, discarding app/src/nonMinifiedRelease/AndroidManifest.xml. Re-bind
        // the build-type overlay manifest here so secondary overlays are exported only in
        // nonMinifiedRelease for on-device profile collection while release keeps exported="false".
        ext.sourceSets.findByName("nonMinifiedRelease")
            ?.manifest
            ?.srcFile("src/nonMinifiedRelease/AndroidManifest.xml")
    }
}

baselineProfile {
    dexLayoutOptimization = true
}

composeCompiler {
    includeSourceInformation.set(false)
    includeTraceMarkers.set(false)
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

room {
    // Exported Room schemas are checked in so every search history schema change is reviewed and
    // shipped with a migration instead of wiping the user's history. The Room plugin copies the schema
    // per variant, avoiding the parallel-build race of the room.schemaLocation KSP argument.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
  // Core
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.window)
  // Fix Android 17 predictive-back crash in transitive navigationevent 1.1.0 (late BackProgressAnimator frame after detach).
  implementation(libs.androidx.navigationevent)
  implementation(libs.androidx.navigationevent.compose)
  implementation(libs.androidx.profileinstaller)
  // The overlay start-up profile, generated on a phone by :baselineprofile.
  baselineProfile(project(":baselineprofile"))
  // Weekly automatic encrypted backups.
  // Passkeys for encrypted backups (Android 14+ uses the system Credential Manager, so no Play services library).
  implementation(libs.androidx.credentials)
  implementation(platform(libs.androidx.compose.bom))

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.material3)
  // No ui-tooling: nothing uses @Preview, and it adds an exported PreviewActivity to debug builds.
  // The empty activity the Compose test rules host screens in; debug builds only.
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  // Robolectric runs Android-dependent code (SharedPreferences, DataStore, Room, ContentResolver) on the JVM.
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.test.core)
  // Screenshot tests (Robolectric native graphics) that pin the UI while it is rebuilt.
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(platform(libs.androidx.compose.bom))
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.hilt.android.testing)
  // Writes real files in the format old versions kept their settings in, for the migration that reads them
  testImplementation(libs.androidx.datastore.preferences)
  kspTest(libs.hilt.android.compiler)

  // Navigation 3 & Serialization
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.kotlinx.serialization.json)

  // Room Database
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)

  // Hilt
  implementation(libs.hilt.android)
  ksp(libs.hilt.android.compiler)
  implementation(libs.hilt.lifecycle.viewmodel.compose)

  // Reads text inside chosen images; Google Play services holds the model, so it adds no native library or model here.
  implementation(libs.mlkit.text.recognition)
  implementation(libs.mlkit.genai.prompt)

  // Graphics Shapes for Material Morph Animations
  implementation(libs.androidx.graphics.shapes)

  // AppFunctions: exposes local search to on-device assistants
  implementation(libs.androidx.appfunctions)
  ksp(libs.androidx.appfunctions.compiler)
}

// The app's code and its unit tests compile with no warnings, as lint runs with zero warnings and no baseline: a
// deprecation or a nullability mismatch fails the build where it is written. A use that has to stay names its reason
// in a @Suppress.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
  if (!name.contains("AndroidTest")) compilerOptions.allWarningsAsErrors.set(true)
}

tasks.register<Zip>("packageNativeDebugSymbols") {
    archiveFileName.set("native-debug-symbols.zip")
    destinationDirectory.set(file("${layout.buildDirectory.get()}/outputs/native-debug-symbols/release"))
    from("${layout.buildDirectory.get()}/intermediates/merged_native_libs/release/mergeReleaseNativeLibs/out/lib")
    dependsOn("mergeReleaseNativeLibs")
}
