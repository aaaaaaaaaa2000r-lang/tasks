import java.util.Properties

plugins { id("com.android.application") }

// Signing details live in island/keystore.properties, which is git-ignored.
val keystore = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.island"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.island"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    signingConfigs {
        if (!keystore.isEmpty) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    flavorDimensions += "access"
    productFlavors {
        create("full")
        // No notification access, which Play Protect blocks when sideloading on the phone.
        create("lite") { versionNameSuffix = "-lite" }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // No dependency metadata blob in the APK: nothing opaque inside.
    dependenciesInfo { includeInApk = false }
}
