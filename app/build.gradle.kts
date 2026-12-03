import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
    alias(libs.plugins.android.git.version)
    kotlin("kapt") // Keep kapt for Hilt for now
}

// Versions come from git tags: x.y.z, x.y.z-canary-n or x.y.z-rc-n (e.g. 1.2.0-rc-1).
androidGitVersion {
    tagPattern = "^[0-9]+\\.[0-9]+\\.[0-9]+(-(canary|rc)-[0-9]+)?$"
    // Base code from the tag numbers: major (0-9), minor (0-99), patch (0-99) → 1.2.0 = 10200.
    codeFormat = "MNNPP"
}

val appVersionName: String = androidGitVersion.name()

// The plugin ignores the -canary-n / -rc-n suffix, so every pre-release of 1.2.0 would share
// one code. Append a stage digit (canary 1, rc 2, final 9) and the pre-release number (00-99),
// so each tag installs as an update: 1.2.0-canary-3 = 10200103, 1.2.0-rc-1 = 10200201,
// 1.2.0 = 10200900.
val appVersionCode: Int = run {
    val pre = Regex("""^\d+\.\d+\.\d+-(canary|rc)-(\d+)""").find(appVersionName)
    val stage = when (pre?.groupValues?.get(1)) {
        "canary" -> 1
        "rc" -> 2
        else -> 9
    }
    val number = pre?.groupValues?.get(2)?.toInt()?.coerceAtMost(99) ?: 0
    val base = androidGitVersion.code()
    if (base == 0) 1 else base * 1000 + stage * 100 + number
}

tasks.register("printVersion") {
    group = "versioning"
    description = "Prints the versionName and versionCode derived from git tags."
    doLast {
        println("versionName=$appVersionName")
        println("versionCode=$appVersionCode")
    }
}

android {
    namespace = "com.dunihuliapps.myglidingassistant" // Adjust to your package
    compileSdk = 35

    val localProperties = Properties()
    val localPropertiesFile = rootProject.file("app_local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { localProperties.load(it) }
    } else {
        logger.warn(
            "app_local.properties not found at ${localPropertiesFile.path}. " +
            "Copy app_local.properties.example to app_local.properties and fill in your own " +
            "values, or the build will fail with a confusing error further down."
        )
    }

    defaultConfig {
        applicationId = "com.dunihuliapps.myglidingassistant"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val googleMapsApiKey = localProperties.getProperty("GOOGLE_MAPS_API_KEY")
            ?: error(
                "GOOGLE_MAPS_API_KEY is missing from app_local.properties. " +
                "Copy app_local.properties.example to app_local.properties and fill in your own key."
            )
        manifestPlaceholders["googleMapsApiKey"] = googleMapsApiKey
        // The Places SDK needs the key at runtime (Places.initialize), unlike the Maps SDK
        // which only reads it from the manifest meta-data.
        buildConfigField("String", "GOOGLE_MAPS_API_KEY", "\"$googleMapsApiKey\"")
    }

    signingConfigs {
        create("release") {
            val storeFilePath = localProperties.getProperty("RELEASE_STORE_FILE")
            if (storeFilePath != null) {
                storeFile = rootProject.file(storeFilePath)
                storePassword = localProperties.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProperties.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProperties.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        // Pre-existing legacy issues (dead layouts, stale translation files) that predate
        // this baseline and have never blocked a build before, since lintVitalRelease only
        // runs for release builds. Tracked for cleanup separately from release signing.
        baseline = file("lint-baseline.xml")
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        viewBinding = true
        dataBinding = true
        compose = true
        buildConfig = true
    }
}

// firebase-analytics's latest play-services-measurement releases are compiled with Kotlin 2.2
// metadata, which this project's Kotlin 2.0.21 toolchain can't read. Pin the last measurement
// release built with compatible metadata until the project does a full Kotlin/Hilt/AGP bump.
configurations.all {
    resolutionStrategy {
        force(
            "com.google.android.gms:play-services-measurement:22.4.0",
            "com.google.android.gms:play-services-measurement-api:22.4.0",
            "com.google.android.gms:play-services-measurement-base:22.4.0",
            "com.google.android.gms:play-services-measurement-impl:22.4.0",
            "com.google.android.gms:play-services-measurement-sdk:22.4.0",
            "com.google.android.gms:play-services-measurement-sdk-api:22.4.0",
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.androidx.legacy.support)

    implementation(libs.picasso)

    // Core Compose libraries
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Integration with Activity & ViewModels
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.compose.material.icons.core)
// In dependencies block
    // In dependencies block
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
// For loading the selected image from a URI:
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation(libs.androidx.ui)
    implementation(libs.androidx.compose.foundation.layout)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)


    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Hilt
    implementation(libs.hilt.android)
    kapt(libs.hilt.compiler)

    // Maps & Serialization
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.maps)
    implementation(libs.play.services.location)

    // Airfield location search + picker map
    implementation(libs.places)
    implementation(libs.maps.compose)

    implementation (files("libs/jdom-2.0.6.jar"))
    implementation (files("libs/jdom-2.0.6-javadoc.jar"))

    // Firebase
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.crashlytics)
    implementation("com.google.firebase:firebase-analytics:22.4.0")

}