import java.util.Properties

fun String.asBuildConfigString(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val supportedHermesDevAbis = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
val hermesDevAbi = providers.gradleProperty("hermes.devAbi").orNull
val candidateKind = providers.gradleProperty("candidate.kind").orElse("review").get()
val candidateLabel = providers.gradleProperty("candidate.label").orElse("Local review").get()
val candidateSourceRef = providers.gradleProperty("candidate.sourceRef").orElse("local").get()
val candidateSourceSha = providers.gradleProperty("candidate.sourceSha").orElse("unknown").get()
val hermesVersionCodeProperty = providers.gradleProperty("hermes.versionCode")
val hermesVersionCode = hermesVersionCodeProperty.orElse(libs.versions.appVersionCode).get()
hermesDevAbi?.let { requestedAbi ->
    require(requestedAbi in supportedHermesDevAbis) {
        "Unsupported hermes.devAbi '$requestedAbi'. Expected one of: " +
            supportedHermesDevAbis.sorted().joinToString()
    }
}

// Rename output artifacts to include the app version. AGP respects
// `archivesName` for both APK (assemble*) and AAB (bundle*) outputs, so
// this single line produces `hermes-relay-<version>-<flavor>-<buildType>`
// filenames across debug, release, and per-flavor variants. The version
// is pulled from libs.versions.toml so bumping via scripts/bump-version.sh
// keeps artifact names in sync with no second source of truth.
base {
    archivesName.set("hermes-relay-${libs.versions.appVersionName.get()}")
}

android {
    // Kotlin package / on-disk source layout / R class namespace. Decoupled
    // from `applicationId` below as of the Axiom-Labs org-account migration:
    // the repo's source tree stays under `com.hermesandroid.relay` (so all
    // 130+ Kotlin files and their package declarations keep working) while
    // the Play Store / Android-system identity lives under `com.axiomlabs.*`.
    // This is an AGP-supported pattern — `namespace` is a build-time concept
    // and `applicationId` is the runtime install identity; they don't have
    // to match.
    namespace = "com.hermesandroid.relay"
    compileSdk = 37

    defaultConfig {
        // Self-hosted build (IDEA-011/012). This is not the Play listing and
        // never ships to Play: it exists only for sideload installs from CI
        // artifacts/releases, so the old Axiom-Labs Play identity is not used.
        //
        // The value must stay a legal RFC 3986 URI scheme: the app's native
        // sign-in return URI is "BuildConfig.APPLICATION_ID://return" and the
        // manifest intent-filter matches on "${applicationId}". Package IDs
        // allow underscores (Java identifier rules), but URI schemes do not —
        // `com.hermesandroid.hermes_relay_script` produced an unparseable URI
        // and broke both the return-URI test and the native sign-in handoff.
        applicationId = "com.hermesandroid.hermesrelay"
        minSdk = 26
        targetSdk = 36
        versionCode = hermesVersionCode.toInt()
        versionName = libs.versions.appVersionName.get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Optional local-only fast path for device iteration. Native voice/VAD
        // dependencies make the universal sideload APK very large, while a
        // connected phone needs only its own ABI. Release and normal debug
        // builds remain universal unless the developer explicitly supplies
        // -Phermes.devAbi=<abi>.
        hermesDevAbi?.let { requestedAbi ->
            ndk {
                abiFilters += requestedAbi
            }
        }

        // Feature flags — DEV_MODE enables all experimental features in debug builds
        buildConfigField("boolean", "DEV_MODE", "false")
        buildConfigField("boolean", "CANDIDATE_BUILD", "false")
        buildConfigField("String", "CANDIDATE_KIND", "".asBuildConfigString())
        buildConfigField("String", "CANDIDATE_LABEL", "".asBuildConfigString())
        buildConfigField("String", "CANDIDATE_SOURCE_REF", "".asBuildConfigString())
        buildConfigField("String", "CANDIDATE_SOURCE_SHA", "".asBuildConfigString())
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            val localProps = rootProject.file("local.properties")
            val props: Properties? = if (localProps.exists()) {
                Properties().apply { localProps.inputStream().use { stream -> load(stream) } }
            } else null

            val keystorePath = System.getenv("HERMES_KEYSTORE_PATH")
                ?: props?.getProperty("hermes.keystore.path")
                ?: "/nonexistent"
            storeFile = rootProject.file(keystorePath)
            storePassword = System.getenv("HERMES_KEYSTORE_PASSWORD")
                ?: props?.getProperty("hermes.keystore.password") ?: ""
            keyAlias = System.getenv("HERMES_KEY_ALIAS")
                ?: props?.getProperty("hermes.key.alias") ?: ""
            keyPassword = System.getenv("HERMES_KEY_PASSWORD")
                ?: props?.getProperty("hermes.key.password") ?: ""
        }
    }

    // ─── Bridge distribution track ───────────────────────────────────────────────
    // The self-hosted app is distributed only through sideload channels. Keep
    // the dimension so the existing sideload source set and variant names stay
    // stable, including the `.sideload` application ID used by installations.
    flavorDimensions += "track"
    productFlavors {
        create("sideload") {
            dimension = "track"
            applicationIdSuffix = ".sideload"
            versionNameSuffix = "-sideload"
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "DEV_MODE", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Use release signing if keystore exists, otherwise fall back to debug signing
            val releaseSigningConfig = signingConfigs.getByName("release")
            signingConfig = if (releaseSigningConfig.storeFile?.exists() == true) {
                releaseSigningConfig
            } else {
                signingConfigs.getByName("debug")
            }
        }
        create("candidate") {
            initWith(getByName("release"))
            applicationIdSuffix = ".script"
            versionNameSuffix = hermesVersionCodeProperty.orNull?.let { "-script-r$it" } ?: "-candidate"
            resValue("string", "app_name", "Hermes Script")
            isDebuggable = false
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "CANDIDATE_BUILD", "true")
            buildConfigField("String", "CANDIDATE_KIND", candidateKind.asBuildConfigString())
            buildConfigField("String", "CANDIDATE_LABEL", candidateLabel.asBuildConfigString())
            buildConfigField("String", "CANDIDATE_SOURCE_REF", candidateSourceRef.asBuildConfigString())
            buildConfigField("String", "CANDIDATE_SOURCE_SHA", candidateSourceSha.asBuildConfigString())
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    sourceSets {
        getByName("main") {
            kotlin.srcDirs("src/main/kotlin")
        }
        getByName("test") {
            kotlin.srcDirs("src/test/kotlin")
        }
        getByName("androidTest") {
            kotlin.srcDirs("src/androidTest/kotlin")
        }
    }

    packaging {
        jniLibs {
            // sherpa-onnx v1.13.4 and the Silero VAD both use ONNX Runtime.
            // Keep them on sherpa's 1.27.0 baseline and package one shared core.
            pickFirsts += "**/libonnxruntime.so"

            // The Android app calls only sherpa's JNI facade. These native C/C++
            // API facades are development surfaces and are not loaded by the app.
            excludes += setOf(
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so",
            )
        }
    }

    // JVM unit tests run against the stubbed Android SDK jar, where every
    // platform API method throws RuntimeException("... not mocked") by
    // default. With returnDefaultValues = true, those stubs instead
    // return the Java defaults (0 / null / false / empty). This unblocks
    // tests that exercise production code calling android.util.Log (which
    // UnattendedAccessManager does defensively in catch blocks) without
    // needing every test to mockkStatic(Log::class). Regression discovered
    // when v0.5.0 CI release caught UnattendedAccessManagerTest's
    // acquireForAction_uninitialized + refreshKeyguardState_threwException
    // both failing with RuntimeException from unmocked Log.w calls.
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric (VoicePlayerTest) needs merged Android resources +
        // manifest on the unit-test classpath to bootstrap its sandbox.
        unitTests.isIncludeAndroidResources = true
        // [POC] Roborazzi runs without its Gradle plugin (the plugin needs AGP's
        // removed TestedExtension). Force record mode via the test-JVM system
        // property the plugin would otherwise inject, so captureRoboImage writes.
        // Heap: the Roborazzi store renders (1080×2160 native graphics) share a
        // worker JVM with the Robolectric suites; Gradle's 512m default OOMs
        // once both are in the same run.
        unitTests.all {
            // Robolectric API 36 accesses FileDescriptor through SharedSecrets.
            // Keep this export in test JVMs only so Android 16 renders run on JDK 21.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
            it.systemProperty("roborazzi.test.record", "true")
            it.maxHeapSize = "2g"
        }

        // On-demand only. Keep each form factor as an individually selected
        // Gradle-managed device; there is deliberately no aggregate matrix
        // task or scheduled emulator job. See docs/android-emulator-testing.md.
        managedDevices {
            localDevices {
                create("compactPhoneApi36") {
                    device = "Pixel 2"
                    apiLevel = 36
                    systemImageSource = "aosp"
                    require64Bit = true
                    testedAbi = "x86_64"
                }
                create("standardPhoneApi36") {
                    device = "Pixel 6"
                    apiLevel = 36
                    systemImageSource = "aosp"
                    require64Bit = true
                    testedAbi = "x86_64"
                }
                create("largePhoneApi36") {
                    device = "Pixel 7 Pro"
                    apiLevel = 36
                    systemImageSource = "aosp"
                    require64Bit = true
                    testedAbi = "x86_64"
                }
                create("foldableApi36") {
                    device = "Pixel Fold"
                    apiLevel = 36
                    systemImageSource = "aosp"
                    require64Bit = true
                    testedAbi = "x86_64"
                }
                create("tabletApi36") {
                    device = "Pixel Tablet"
                    apiLevel = 36
                    systemImageSource = "aosp"
                    require64Bit = true
                    testedAbi = "x86_64"
                }
                create("futureApi37Ps16k") {
                    device = "Pixel 7 Pro"
                    apiLevel = 37
                    systemImageSource = "google_apis_playstore"
                    require64Bit = true
                    testedAbi = "x86_64"
                    pageAlignment =
                        com.android.build.api.dsl.ManagedVirtualDevice.PageAlignment.FORCE_16KB_PAGES
                }
            }
        }
    }
}

kotlin {
    jvmToolchain(17)
}

// [screenshots] Host-side screenshot tests render MessageBubble -> MarkdownContent,
// whose code-highlighter (dev.snipme.highlights) ships Java-21 bytecode. The build
// toolchain pins test execution to JDK 17, which can't load class-file v65, so run
// unit tests on a 21 JVM. Compile target stays 17; on-device (dexed) is unaffected.
// foojay (settings.gradle.kts) auto-provisions the 21 JDK if absent.
tasks.withType<Test>().configureEach {
    javaLauncher.set(
        javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    )
}

dependencies {
    // Compose BOM
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Compose
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)

    // Navigation
    implementation(libs.navigation.compose)

    // Lifecycle
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.process)

    // Activity
    implementation(libs.activity.compose)
    implementation(libs.browser)
    implementation(libs.appcompat)

    // Core
    implementation(libs.core.ktx)

    // Networking
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)

    // Media3 ExoPlayer + lifecycle-aware Compose video surface.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui.compose)

    // android-vad Silero — on-device VAD for barge-in (B2)
    // Bundled ONNX Silero model (~2.2 MB); pulled from JitPack.
    implementation(libs.android.vad.silero)

    // Experimental, opt-in local keyword spotting. Models are downloaded only
    // after the user enables the feature; no model binary is bundled in APKs.
    // Keep the shared runtime aligned with sherpa-onnx v1.13.4.
    implementation(libs.onnxruntime.android)
    implementation(libs.sherpa.onnx)

    // Markdown rendering
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)

    // Coil 3 — async image loading for generated images in chat
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)
    implementation(libs.exifinterface)

    // QR Code scanning (ML Kit + CameraX)
    implementation(libs.mlkit.barcode)
    // Bundled Latin recognizer: arena power OCR must also work without Play Services.
    implementation(libs.mlkit.text.recognition)
    implementation(libs.zxing.core)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    // Haze (glassmorphism blur)
    implementation(libs.haze)
    implementation(libs.haze.materials)

    // Window size class for responsive layout
    implementation("androidx.compose.material3:material3-window-size-class")

    // Serialization
    implementation(libs.kotlinx.serialization.json)

    // Security
    implementation(libs.security.crypto)
    // Force a Tink newer than security-crypto's transitive one — older Tink's
    // HybridConfig removeFirst()/removeLast() trips the Android-15 crash lint.
    implementation(libs.tink.android)

    // DataStore
    implementation(libs.datastore.preferences)
    implementation(libs.glance.appwidget)

    // Splash Screen
    implementation(libs.splashscreen)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotlinx.serialization.json)
    // MockWebServer for ADR 24 EndpointResolver tests — probes HEAD /health
    // across priority groups against real local sockets so the behavior we
    // validate matches on-device.
    testImplementation(libs.okhttp.mockwebserver)
    // Konsist — enforces the ADR 34 upstream/relay/shared package fence as a JUnit test
    testImplementation(libs.konsist)
    androidTestImplementation(libs.compose.ui.test.junit4)
    // Compose UI Test still declares Espresso 3.5.0 transitively. API 37
    // removed the reflected InputManager.getInstance() seam; Espresso 3.7.0
    // uses Context.getSystemService and is the current stable AndroidX line.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    // On-device vanilla-Gateway contract tests exercise the production
    // Dashboard ticket + WebSocket stack over real loopback sockets.
    androidTestImplementation(libs.okhttp.mockwebserver)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // [POC] Roborazzi host-side screenshot rendering (src/test, Robolectric).
    // Renders real composables on the JVM at an exact canvas — no device, no
    // status bar, no clipping. See StoreScreenshotTest.
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.76.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.76.0")
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.compose.ui.test.manifest)
    testImplementation("androidx.test.ext:junit:1.3.0")
}


// IDEA-011 acceptance alias: candidate remains a build type, while this task
// assembles its sideload variant and stages the APK under the contracted path.
tasks.register<Sync>("assembleCandidateDebug") {
    dependsOn("assembleSideloadCandidate")
    from(layout.buildDirectory.dir("outputs/apk/sideload/candidate"))
    into(layout.buildDirectory.dir("outputs/apk/candidate/debug"))
}
