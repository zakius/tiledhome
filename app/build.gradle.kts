plugins {
    id("com.android.application")
}

android {
    namespace = "com.zakius.tiledhome"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.zakius.tiledhome"
        minSdk = 29
        targetSdk = 36
        versionCode = providers.gradleProperty("tiledhome.versionCode").get().toInt()
        versionName = providers.gradleProperty("tiledhome.versionName").get()
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    packaging.resources.excludes += listOf("kotlin/**", "META-INF/**", "DebugProbesKt.bin")
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

// The app itself has no dependencies besides Kotlin's standard library. Keep it that way: every library adds start-up
// work to a process Android restarts whenever memory runs low.
dependencies {
    testImplementation("junit:junit:4.13.2")
    // android.jar holds only stubs of org.json, which throw in a unit test.
    testImplementation("org.json:json:20250517")
}
