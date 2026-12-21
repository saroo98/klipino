import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("com.android.application") }

android {
    namespace = "app.klipino"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "app.klipino"
        minSdk = 30
        targetSdk = 37
        versionCode = 21
        versionName = "2.0.0"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        manifestPlaceholders["tileLabel"] = "@string/tile_name"
        testInstrumentationRunner = "app.klipino.UiSmokeInstrumentation"
    }
    buildFeatures { aidl = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Klipino's own release key (ClipHistory up to 1.4.9 used an earlier key). Its certificate is pinned in the F-Droid recipe.
    val signingFile = rootProject.file(".signing/klipino.jks")
    val passwordFile = rootProject.file(".signing/password.txt")
    if (!providers.gradleProperty("unsignedRelease").isPresent && signingFile.exists() && passwordFile.exists()) {
        signingConfigs.create("personal") {
            storeFile = signingFile
            storePassword = passwordFile.readText().trim()
            keyAlias = "klipino"
            keyPassword = passwordFile.readText().trim()
            enableV2Signing = true // v2 and v3, as tools/build-windows.ps1 signs.
            enableV3Signing = true
        }
    }
    buildTypes {
        getByName("debug") {
            if (providers.gradleProperty("validationBuild").isPresent) {
                applicationIdSuffix = ".validation"
                versionNameSuffix = "-validation"
                manifestPlaceholders["appLabel"] = "Klipino validation"
                manifestPlaceholders["tileLabel"] = "Clipboard validation"
            }
        }
        getByName("release") {
            isMinifyEnabled = false // UserService entry point is reflectively loaded by Shizuku.
            isDebuggable = false
            // No Git revision inside the APK, so the release tag, a later documentation commit
            // or a source archive all build the same file as the tested commit.
            vcsInfo { include = false }
            if (signingConfigs.findByName("personal") != null) signingConfig = signingConfigs.getByName("personal")
        }
    }
    lint { abortOnError = true; checkReleaseBuilds = true }
    // No encrypted dependency block in the APK signing block: only Google could read it,
    // F-Droid's scanner flags it, and it makes every signed build differ.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}
