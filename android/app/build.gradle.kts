plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.youxufkhan.carozerra"
    compileSdk = 36
    // minSdk 21 so older head units install it; NewApi keeps newer calls guarded.
    lint {
        checkOnly += "NewApi"
        abortOnError = true
        textReport = true
        textOutput = file("stdout")
    }

    defaultConfig {
        applicationId = "io.github.youxufkhan.carozerra"
        minSdk = 21
        targetSdk = 36
        versionCode = 3
        versionName = "1.5.1-modos"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.util APIs newer than the device (e.g. computeIfAbsent) on Android 5-6.
        isCoreLibraryDesugaringEnabled = true
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
}

// The APK carries no Pioneer clips or photo: only the original test clip in
// src/main/assets/clips/. The rest is downloaded by the app (ClipDownloader).
