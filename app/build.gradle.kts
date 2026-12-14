import com.android.build.api.variant.FilterConfiguration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val versionMajor = 2
val versionMinor = 0
val versionPatch = 1
val baseVersionCode = (versionMajor * 1_000_000) + (versionMinor * 10_000) + (versionPatch * 100)
val appVersionName = "$versionMajor.$versionMinor.$versionPatch"

val signingProps = Properties().apply {
    val propsFile = rootProject.file("signing.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}

fun signingProp(envKey: String, propKey: String): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: signingProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.otium.lab"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.otium.scanner"
        minSdk = 26
        targetSdk = 35
        versionCode = baseVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val keystorePath = signingProp("ANDROID_KEYSTORE_PATH", "storeFile") ?: "signing/otium-scanner-release.jks"
            val keystoreFile = file(keystorePath)
            val storePass = signingProp("ANDROID_KEYSTORE_PASSWORD", "storePassword")
            val alias = signingProp("ANDROID_KEY_ALIAS", "keyAlias")
            val keyPass = signingProp("ANDROID_KEY_PASSWORD", "keyPassword")

            if (keystoreFile.exists() && storePass != null && alias != null && keyPass != null) {
                storeFile = keystoreFile
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = true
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Enforce strict release signing (never allow unsigned or debug-signed release APKs)
gradle.taskGraph.whenReady {
    val buildingReleaseApk = allTasks.any {
        it.path == ":app:packageRelease" || it.path == ":app:assembleRelease"
    }
    if (buildingReleaseApk) {
        val rel = android.signingConfigs.getByName("release")
        if (rel.storeFile == null || !rel.storeFile!!.exists() ||
            rel.storePassword.isNullOrBlank() || rel.keyAlias.isNullOrBlank() || rel.keyPassword.isNullOrBlank()
        ) {
            throw GradleException(
                "Release signing credentials missing! Provide ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, " +
                    "and ANDROID_KEY_PASSWORD via environment variables or gitignored signing.properties."
            )
        }
    }
}

// Monotonic versionCode per ABI so arm64-v8a is preferred over universal
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val abiOffset = when (abi) {
                "arm64-v8a" -> 2
                else -> 1
            }
            output.versionCode.set(baseVersionCode + abiOffset)
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    // CameraX
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // Network & In-App Updater
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)

    // Performance & Ahead-of-Time (AOT) Baseline Profile Execution
    implementation(libs.androidx.profileinstaller)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    debugImplementation(libs.androidx.ui.tooling)
}
