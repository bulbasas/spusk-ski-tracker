import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The same key as the phone app: the Data Layer connects only apps with one package name and one signature.
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) } }

android {
    namespace = "app.spusk.wear"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.spusk" // the same as the phone app, see above
        minSdk = 30                 // Wear OS 3: Galaxy Watch 4 and newer
        targetSdk = 36
        // Play Console wants a code of its own for every APK of one package: 100000 + the code of the phone app.
        versionCode = 100_000 + providers.gradleProperty("spusk.versionCode").get().toInt()
        versionName = providers.gradleProperty("spusk.versionName").get()
    }

    signingConfigs {
        if (keystoreFile.exists()) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear)
    implementation(libs.wear.ongoing)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.complications)
    implementation(libs.health.services)
    implementation(libs.play.services.wearable)
    implementation(libs.guava)
    // Not used here, but Google Play services bring an old one that breaks the permission requests of the activity.
    implementation(libs.androidx.fragment)
    testImplementation(libs.junit)
}
