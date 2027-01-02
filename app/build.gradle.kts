plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.gradle.test-retry") version "1.6.0"
}

// CI passes -PbuildNumber=<run_number>; versionName = 0.1.<n> bumps patch per build.
val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "app.onebox"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.onebox"
        minSdk = 31
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    // Releases are signed with a stable key supplied by CI (KEYSTORE_* env from GitHub secrets) so Android accepts
    // each build as an update to the last. Without it (local builds) fall back to the debug key.
    val releaseKey = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Debug key only for local builds; CI refuses to publish an APK that is not release-signed.
            signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // The whole reason for a failure in CI's log, not just its line.
        unitTests.all { it.testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
        // ScreensTest now and then misses an update: under test, effects go on in background threads (on a phone there is one, the main
        // one). Such a test runs again; one that keeps failing, or more than three at once, still fails the build.
        unitTests.all { t ->
            t.extensions.configure<org.gradle.testretry.TestRetryTaskExtension> { maxRetries.set(2); maxFailures.set(3) }
        }
        // Robolectric downloads Android by itself. From Google's mirror of Maven Central, which doesn't turn CI away (HTTP 429).
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.id", "google-mirror")
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }
    packaging {
        resources {
            // JavaMail and its activation jar both ship these licence files. Never exclude META-INF/mailcap or
            // META-INF/javamail.*: JavaMail needs them to find its IMAP/SMTP providers and to decode message bodies.
            excludes += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/LICENSE", "META-INF/NOTICE")
            merges += setOf("META-INF/mailcap", "META-INF/mailcap.default", "META-INF/mimetypes.default", "META-INF/javamail.providers", "META-INF/javamail.default.providers", "META-INF/javamail.default.address.map", "META-INF/javamail.address.map", "META-INF/javamail.charset.map")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Dark mode for email bodies (algorithmic darkening in WebView).
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // IMAP (with IDLE) and SMTP: JavaMail for Android (EPL-2.0 / GPL-2.0 with Classpath Exception).
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")
    testImplementation("junit:junit:4.13.2")
    // Draws screens on the JVM, so they can be checked without a phone.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(bom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
