plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.mbanucu.opencodesetup"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "io.github.mbanucu.opencodesetup"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = libs.versions.appVersionCode.get().toInt()
        versionName = libs.versions.appVersionName.get()
        // The instrumented end-to-end tests drive the app through UI Automator,
        // which is the accessibility event stream, not screenshots. The custom
        // runner connects UiAutomation without suppressing screenstream's
        // accessibility service, so the background recorder stays on.
        testInstrumentationRunner =
            "io.github.mbanucu.opencodesetup.RecordingTestRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    }

    // Reproducible builds.  AGP otherwise embeds a dependency metadata blob that
    // carries the absolute build path, and generates BuildConfig.java from the
    // build environment; neither adds anything the app uses.  With both off, two
    // clean builds of the same commit produce byte-identical APKs.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        buildConfig = false
    }

    // No AndroidX, no remote networking, no analytics: the whole app is the framework
    // Activity, the native terminal page and a BroadcastReceiver.
    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

// The instrumented dependencies are the only ones the test APKs resolve; the
// app itself adds the shared setup framework, the two pinned Termux RUN_COMMAND
// artifacts and the native terminal module.  The lockfile pins every module
// that androidTest resolves,
// which is what makes an offline build use the same set as CI.  It does not
// touch the unit tests or the release APK.
dependencyLocking {
    lockMode.set(org.gradle.api.artifacts.dsl.LockMode.STRICT)
}
configurations.configureEach {
    if (name.endsWith("AndroidTestCompileClasspath") ||
        name.endsWith("AndroidTestRuntimeClasspath")
    ) {
        resolutionStrategy.activateDependencyLocking()
    }
}

// The RUN_COMMAND intent builder and its device-free result parser.  All other
// Termux strings (permission, package, bash path, home) are this app's own
// wrapper's; only the intent shape comes from the library.
dependencies {
    implementation(libs.termux.run.command)
    implementation(libs.termux.result)

    // The native terminal for every terminal page.
    // GPL-3.0-or-later, like this app; it brings no transitive dependencies and
    // is only linked into the APK, never loaded from the network.
    implementation(libs.android.accessible.terminal)

    // The shared setup framework: preflight, flow, screens and transport.  This
    // app supplies the opencode recipe and keeps its own native TUI page.
    implementation(libs.termux.setup.framework)

    // Device-free formatting test for the text written to last-result.txt.
    testImplementation(libs.junit)

    // Test-only, and never packaged: UI Automator and the runner live in the
    // separate androidTest APK.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
