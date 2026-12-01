plugins {
  alias(libs.plugins.android.application)
  // Unused plugins commented out for pure standard-Android Java build:
  // alias(libs.plugins.kotlin.compose)
  // alias(libs.plugins.google.devtools.ksp)
  // alias(libs.plugins.secrets)
  // alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.glassshield.kxmpzq"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Use AGP's standard debug signing configuration; no private keystore file is required.
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = false
    buildConfig = true
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Pure standard android.* Java build: all AndroidX, Compose, Google, and third-party
// libraries are intentionally commented out so zero external libraries are packaged.
dependencies {
  testImplementation(libs.junit)
}

// Custom Gradle Tasks: Automatically create root DRANDI/ folder and copy the built APK
// after assembleDebug or assembleRelease succeeds, keeping a stable filename.
val drandiOutputDir = rootProject.layout.projectDirectory.dir("DRANDI")

val copyDebugApkToDrandi by tasks.registering(Copy::class) {
  group = "distribution"
  description = "Creates DRANDI directory at project root and copies the debug APK."
  from(layout.buildDirectory.dir("outputs/apk/debug")) {
    include("*.apk")
    rename { "GlassShield-debug.apk" }
  }
  into(drandiOutputDir)
}

val copyReleaseApkToDrandi by tasks.registering(Copy::class) {
  group = "distribution"
  description = "Creates DRANDI directory at project root and copies the release APK."
  from(layout.buildDirectory.dir("outputs/apk/release")) {
    include("*.apk")
    rename { "GlassShield-release.apk" }
  }
  into(drandiOutputDir)
}

tasks.configureEach {
  if (name == "assembleDebug") {
    finalizedBy(copyDebugApkToDrandi)
  } else if (name == "assembleRelease") {
    finalizedBy(copyReleaseApkToDrandi)
  }
}
