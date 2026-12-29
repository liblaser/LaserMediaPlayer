import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    /* AGP 9 compiles Kotlin itself: no Kotlin Android plugin. */
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val appVersion = "0.2.4"

/* F-Droid's build, asked for with -Pfdroid: F-Droid updates the app, which
 * then does not look for its releases itself. Without it, the build released
 * on GitHub. */
val fdroid = providers.gradleProperty("fdroid").isPresent

/* libaacs in the APK, asked for with -Plibaacs: built beforehand by
 * external/build-libaacs.sh into app/libaacs/<abi>/libaacs.so. Without it,
 * AACS discs need the libaacs provider APK. */
val libaacs = providers.gradleProperty("libaacs").isPresent

/* The ABIs of the libVLC AAR - and of libaacs. */
val abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
if (libaacs) {
    val missing = abis.filter { !file("libaacs/$it/libaacs.so").isFile }
    if (missing.isNotEmpty())
        throw GradleException("-Plibaacs: no libaacs.so for ${missing.joinToString()} in " +
                "app/libaacs - run external/build-libaacs.sh first")
}

/* Without libVLC, asked for with -PtestsOnly: GitHub has no AAR, only the
 * Java classes in it, enough to compile the app, test it and lint it:
 * libvlc-classes.jar, which external/build-libvlc.sh writes with the AAR. An
 * APK built so plays nothing. */
val testsOnly = providers.gradleProperty("testsOnly").isPresent

/* The release key, from keystore.properties at the project's root - not in
 * git: storeFile, storePassword, keyAlias, keyPassword. Without it, a
 * release build comes out unsigned. */
val keystore = rootProject.file("keystore.properties").takeIf { it.isFile }
    ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }

/* The APKs' and bundles' names: LaserMediaPlayer-0.2.0-release.apk rather
 * than app-release.apk - LaserMediaPlayer-0.2.0-fdroid-release.apk for
 * F-Droid's build, -libaacs- with libaacs in the APK. */
base {
    archivesName = "LaserMediaPlayer-$appVersion" + (if (fdroid) "-fdroid" else "") +
            (if (libaacs) "-libaacs" else "")
}

android {
    namespace = "io.github.pierrebog.lasermediaplayer"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.pierrebog.lasermediaplayer"
        minSdk = 23
        targetSdk = 37
        /* One more at each release: Android and F-Droid tell a newer version
         * by it, not by its name. */
        versionCode = 3
        versionName = appVersion
        buildConfigField("boolean", "UPDATE_CHECK", (!fdroid).toString())
        buildConfigField("boolean", "LIBAACS_BUNDLED", libaacs.toString())
        ndk {
            //noinspection ChromeOsAbiSupport
            abiFilters += abis
        }
    }

    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        /* Installable beside the release: its own package, files and
         * settings, and its own name in the launcher (src/debug/res). */
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
            /* R8: the code nothing calls left out, the rest optimized - see
             * proguard-rules.pro. Not without libVLC's classes, which it
             * would miss. */
            isMinifyEnabled = !testsOnly
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        /* libvlc.so is large; keep it compressed in the APK. Extracted on
         * install, into the native library directory, as libaacs.so is
         * looked for (NativeEnvironment). */
        jniLibs.useLegacyPackaging = true
    }
    testOptions {
        /* The tests run on the PC, where Android's classes are empty: they
         * answer 0 or null - a log, the version - rather than fail. */
        unitTests.isReturnDefaultValues = true
    }
    /* libaacs.so beside libVLC's libraries. */
    if (libaacs) sourceSets.getByName("main") {
        jniLibs.directories.add("libaacs")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    /* libVLC 4 built by libvlcjni with laser, liblaser, libdvdcss and
     * libaacs support - see app/libs/README.md. */
    if (testsOnly) {
        compileOnly(files("libs/libvlc-classes.jar"))
        testImplementation(files("libs/libvlc-classes.jar"))
    } else
        implementation(files("libs/libvlc-release.aar"))
    implementation(libs.androidx.annotation)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    /* The player's media session: system controls, media keys, headsets. */
    implementation(libs.androidx.media3.session)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    /* Android's own JSON classes: the usual ones treat a null otherwise. */
    testImplementation(libs.android.json)
}
