import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Numéro de version : celui de la compilation GitHub (voir .github/workflows/android.yml), 1 sur un ordinateur.
val build = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
val keystore: String? = System.getenv("KEYSTORE_FILE")

android {
    namespace = "fr.kilinc.namazvakti"
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.kilinc.namazvakti"   // ne change jamais : Android y verrait une autre appli
        minSdk = 26
        targetSdk = 36
        versionCode = build
        versionName = "1.$build"
    }
    buildToolsVersion = "36.0.0"
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storeType = "PKCS12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEYSTORE_ALIAS")
        }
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
    androidResources { generateLocaleConfig = true }
    testOptions { unitTests { isIncludeAndroidResources = true } }
    lint {
        disable += listOf("SpUsage", "MissingTranslation")   // widgets : tailles fixes, sinon le texte déborde avec une grande police
        abortOnError = true
    }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    implementation("com.google.androidbrowserhelper:androidbrowserhelper:2.6.2")   // le site en plein écran, par Chrome
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
