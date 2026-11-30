import java.util.Properties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

fun isPrivateIpv4(value: String): Boolean {
    val parts = value.split('.')
    if (parts.size != 4) return false
    val numbers = parts.map { it.toIntOrNull() ?: return false }
    if (numbers.any { it !in 0..255 }) return false
    return numbers[0] == 10 ||
        (numbers[0] == 172 && numbers[1] in 16..31) ||
        (numbers[0] == 192 && numbers[1] == 168)
}

val homeLanHost = providers.gradleProperty("ayu.updateLanHost").orNull?.trim().orEmpty()
if (homeLanHost.isNotEmpty()) {
    require(isPrivateIpv4(homeLanHost)) {
        "ayu.updateLanHost must be a literal RFC1918 IPv4 address"
    }
}

val versionFile = rootProject.file("version.properties")
val versionProperties = Properties().apply {
    if (versionFile.isFile) versionFile.inputStream().use { load(it) }
}
val projectRoot = rootProject.projectDir.parentFile
fun gitOutput(vararg arguments: String): String = runCatching {
    val process = ProcessBuilder("git", "-C", projectRoot.absolutePath, *arguments)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    process.waitFor()
    output
}.getOrDefault("")
val gitSha = gitOutput("rev-parse", "--short=12", "HEAD").ifBlank { "unknown" }
val gitDirty = gitOutput("status", "--porcelain", "--untracked-files=no")
    .lineSequence()
    .any { line -> line.isNotBlank() && !line.endsWith("android/version.properties") }
val buildTimestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
val configuredVersionCode = providers.gradleProperty("ayu.versionCode").orNull?.let {
    it.toIntOrNull()?.takeIf { code -> code > 0 }
        ?: error("ayu.versionCode must be a positive integer")
} ?: versionProperties.getProperty("versionCode")?.toIntOrNull()?.takeIf { it > 0 }
val configuredVersionName = providers.gradleProperty("ayu.versionName").orNull?.let {
    it.trim().takeIf { name -> name.matches(Regex("[0-9A-Za-z._-]+")) }
        ?: error("ayu.versionName must contain only letters, digits, '.', '_' or '-'")
} ?: versionProperties.getProperty("versionName")?.trim()
    ?.takeIf { name -> name.matches(Regex("[0-9A-Za-z._-]+")) }
val configuredApplicationId = providers.gradleProperty("ayu.applicationId").orNull?.let {
    it.trim().takeIf { name -> name.matches(Regex("[A-Za-z0-9._]+")) }
        ?: error("ayu.applicationId must contain only letters, digits, '.' or '_'")
} ?: "com.ayurust.app"
val buildInfoDir = file("build/generated/ayuBuildInfo/assets").apply { mkdirs() }
File(buildInfoDir, "build-info.properties").writeText(
    """
    versionName=${configuredVersionName ?: "0.1.0"}
    versionCode=${configuredVersionCode ?: 1}
    applicationId=$configuredApplicationId
    buildId=${configuredVersionName ?: "0.1.0"}-$gitSha${if (gitDirty) "-dirty" else ""}-$buildTimestamp
    gitSha=$gitSha
    timestamp=$buildTimestamp
    """.trimIndent() + "\n",
)


val homeLanResDir = file("build/generated/ayuHomeUpdate/res")
if (homeLanHost.isNotEmpty()) {
    val xmlDir = File(homeLanResDir, "xml").apply { mkdirs() }
    File(xmlDir, "network_security_config_lan.xml").writeText(
        """
        <?xml version="1.0" encoding="utf-8"?>
        <!-- Referenced from the manifest through the ayuNetworkSecurityConfig
             placeholder; lint cannot resolve it, hence tools:ignore. -->
        <network-security-config xmlns:tools="http://schemas.android.com/tools"
            tools:ignore="UnusedResources">
            <base-config cleartextTrafficPermitted="false" />
            <domain-config cleartextTrafficPermitted="true">
                <domain includeSubdomains="false">$homeLanHost</domain>
                <domain includeSubdomains="false">10.0.2.2</domain>
                <domain includeSubdomains="false">localhost</domain>
                <domain includeSubdomains="false">127.0.0.1</domain>
            </domain-config>
        </network-security-config>
        """.trimIndent() + "\n",
    )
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

    sourceSets.getByName("main").res.srcDir(homeLanResDir)
    sourceSets.getByName("main").assets.srcDir(buildInfoDir)

    defaultConfig {
        applicationId = configuredApplicationId
        minSdk = 26
        targetSdk = 35
        versionCode = configuredVersionCode ?: 1
        versionName = configuredVersionName ?: "0.1.0"
        manifestPlaceholders["ayuNetworkSecurityConfig"] =
            if (homeLanHost.isNotEmpty()) "network_security_config_lan" else "network_security_config"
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
        buildConfigField("String", "AYU_UPDATE_LAN_HOST", "\"$homeLanHost\"")
        buildConfigField("String", "AYU_GIT_SHA", "\"$gitSha\"")
        buildConfigField("String", "AYU_BUILD_TIMESTAMP", "\"$buildTimestamp\"")
        buildConfigField(
            "String",
            "AYU_BUILD_ID",
            "\"${configuredVersionName ?: "0.1.0"}-$gitSha${if (gitDirty) "-dirty" else ""}-$buildTimestamp\"",
        )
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

    // Debug-only TDLib spike: the library is copied from `.tools/tdlib-out`
    // (never committed) and packaged only when the spike flag is set, so a
    // normal debug build keeps its previous size.
    if (providers.gradleProperty("ayu.tdlibSpike").orNull == "true") {
        sourceSets.getByName("debug").jniLibs.srcDir(layout.buildDirectory.dir("tdlibJniLibs"))
    }
}

val tdlibSpikeRequested = providers.gradleProperty("ayu.tdlibSpike").orNull == "true"

val copyTdlibSpikeLibrary by tasks.registering {
    val source = rootProject.file("../.tools/tdlib-out/libtdjson.so")
    val target = layout.buildDirectory.dir("tdlibJniLibs/arm64-v8a")
    doLast {
        if (!source.isFile) {
            if (tdlibSpikeRequested) {
                throw GradleException("libtdjson.so is missing; run .tools/build-tdlib-android.sh")
            }
            return@doLast
        }
        val directory = target.get().asFile.apply { mkdirs() }
        source.copyTo(directory.resolve("libtdjson.so"), overwrite = true)
    }
}

tasks.named("preBuild").configure {
    if (tdlibSpikeRequested) dependsOn(copyTdlibSpikeLibrary)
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
    implementation(libs.coil.compose)
    // System media session (notification, lockscreen, media buttons). The
    // version follows the catalog entry shared with the recorder module.
    implementation("androidx.media3:media3-session:${libs.versions.media3.get()}")

    val compose = platform(libs.androidx.compose.bom)
    implementation(compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Compile-time JNA for the debug-only TDLib JSON spike; runtime already
    // ships JNA through :core:data.
    debugImplementation("net.java.dev.jna:jna:5.15.0@aar")

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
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
