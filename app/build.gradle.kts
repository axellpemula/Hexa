plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// .NET decompiler payload jar, assembled in CI from the throwaway host
// app's generated Java stubs (Stage 0b). Absent in local builds without
// the .NET SDK — the dependency below is conditional on its existence.
val decompilerJarFile = file("libs/decompiler.jar")

android {
    namespace = "com.hexa.dump"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.hexa.dump"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        vectorDrawables.useSupportLibrary = true
    }

    val releaseStore = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
    val releaseStorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
    val releaseAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
    val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
    val canSignRelease = listOf(releaseStore, releaseStorePassword, releaseAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

    if (canSignRelease) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStore!!)
                storePassword = releaseStorePassword
                keyAlias = releaseAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // R8 kept off: the app is validated only through CI + device installs,
            // so prefer runtime correctness over size until there is a test loop for it.
            isMinifyEnabled = false
            isShrinkResources = false
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].java.srcDir("src/main/kotlin")

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        jniLibs {
            // Legacy packaging extracts native libs as plain files in
            // nativeLibraryDir. The root process-dump helper (a PIE shipped
            // as libmemdump.so) is executed from there under su, so it must
            // exist as a real executable file, not only inside the APK.
            useLegacyPackaging = true
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.topjohnwu.libsu.core)
    // .NET decompiler payload (Stage 0b hand-assembled host parts): built
    // in CI from the throwaway .NET host app into app/libs/decompiler.jar
    // (+ jniLibs .so files). The bridge is reflection-based, so the module
    // still compiles when the jar is absent (local builds without the
    // .NET SDK) and the feature simply reports itself unavailable.
    if (decompilerJarFile.exists()) implementation(files(decompilerJarFile))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
