import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("com.chaquo.python") version "16.0.0"
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.ayurust.app"
    compileSdk = 35

    // Opt-in per-ABI APKs for store uploads: -Payu.abiSplits=true.
    // The universal APK is still produced, so side-loading keeps working.
    if (providers.gradleProperty("ayu.abiSplits").orNull == "true") {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "x86_64")
                isUniversalApk = true
            }
        }
    }

    defaultConfig {
        applicationId = "com.ayurust.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        // Optional developer credentials for distributable builds. Local builds
        // leave these empty and show the setup screen instead.
        val bundledApiId = providers.gradleProperty("ayu.apiId").orNull?.toIntOrNull() ?: 0
        val bundledApiHash = providers.gradleProperty("ayu.apiHash").orNull.orEmpty()
        buildConfigField("int", "AYU_API_ID", bundledApiId.toString())
        buildConfigField("String", "AYU_API_HASH", "\"$bundledApiHash\"")
        // Optional self-update manifest; users can also override it in Settings.
        val bundledUpdateUrl = providers.gradleProperty("ayu.updateUrl").orNull.orEmpty()
        buildConfigField("String", "AYU_UPDATE_URL", "\"$bundledUpdateUrl\"")
        ndk {
            // Keep only ABIs with a Rust core. JNA publishes desktop/legacy
            // ABIs; installing on a device without libayu_ffi.so would crash.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(
                    keystoreProperties.getProperty("storeFile")
                        ?: error("keystore.properties is missing storeFile"),
                )
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // Macrobenchmark measures a non-debuggable build with the debug signing
        // key. Never shipped.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/*.kotlin_module",
        )
        jniLibs.useLegacyPackaging = false
    }

    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("rustJniLibs"))
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:data"))
    implementation(project(":feature:chats"))
    implementation(project(":feature:recorder"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.zxing.core)
    implementation(libs.androidx.profileinstaller)

    val compose = platform(libs.androidx.compose.bom)
    implementation(compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui)
    androidTestImplementation(libs.androidx.espresso.core)
}

val rustOutDir = layout.buildDirectory.dir("rustJniLibs")
val rustBuildRequested = providers.gradleProperty("ayu.buildRust").orNull == "true"

val cargoBuildAndroid by tasks.registering(Exec::class) {
    group = "rust"
    description = "Cross-compiles the Rust core for Android ABIs (requires NDK + cargo)."
    val scriptDir = rootProject.file("../scripts")
    val outDir = rustOutDir.get().asFile
    outDir.mkdirs()
    workingDir = rootProject.projectDir
    if (System.getProperty("os.name").lowercase().contains("windows")) {
        commandLine(
            "powershell",
            "-NoProfile",
            "-ExecutionPolicy", "Bypass",
            "-File", File(scriptDir, "build-rust-android.ps1").absolutePath,
            "-OutDir", outDir.absolutePath,
        )
    } else {
        commandLine(
            "bash",
            File(scriptDir, "build-rust-android.sh").absolutePath,
            outDir.absolutePath,
        )
    }
}

if (rustBuildRequested) {
    tasks.named("preBuild").configure { dependsOn(cargoBuildAndroid) }
}
