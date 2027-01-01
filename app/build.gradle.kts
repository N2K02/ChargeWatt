import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val appVersion = (findProperty("appVersion") as String?) ?: "1.0"
require(Regex("""\d+\.\d""").matches(appVersion)) { "Version must be one decimal place" }
val appVersionCode = (findProperty("appVersionCode") as String?)?.toIntOrNull()
    ?: appVersion.split(".").let { it[0].toInt() * 10 + it[1].toInt() }
val appVersionSuffix = (findProperty("appVersionSuffix") as String?) ?: ""
android {
    // Only the exact external automatic-updater notification lint finding.
    // Manual-only host; the manifest intentionally removes POST_NOTIFICATIONS.
    lint { baseline = file("lint-baseline.xml") }
    ndkVersion = "28.2.13676358"
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/nativeAppJni").get().asFile)
    namespace = "dev.n2k02.chargewatt"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "dev.n2k02.chargewatt"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion + appVersionSuffix
    }
    buildTypes {
        getByName("debug") { versionNameSuffix = "-debug" }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}
// Immutable shared dashboard AAR verified by library PR and signed release consumer.
val themeVersion = "0.1.0-exp-bbf520932885"
configurations.configureEach {
    resolutionStrategy.force("dev.n2k02:theme:$themeVersion")
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("dev.n2k02:theme:$themeVersion") { version { strictly(themeVersion) } }
    implementation("dev.n2k02:updater:0.1.0-exp-f5b2db900457") { version { strictly("0.1.0-exp-f5b2db900457") } }
    implementation("androidx.compose.material3:material3:1.6.0-alpha03")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
tasks.register("verifySharedLibraries") {
    group = "verification"
    doLast {
        val modules = configurations.getByName("implementation").dependencies
            .filter { it.group == "dev.n2k02" }.associate { it.name to it.version }
        check(modules["theme"] == themeVersion && modules["updater"] == "0.1.0-exp-f5b2db900457") {
            "Use approved theme $themeVersion and updater 0.1.0-exp-f5b2db900457"
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn("verifySharedLibraries")
}


// Material3's expressive APIs are alpha ABI. Check the selected module, not
// merely the declaration: a BOM or transitive dependency can silently change it.
val verifyComposeMaterial3RuntimeAbi by tasks.registering {
    group = "verification"
    doLast {
        val expected = "1.6.0-alpha03"
        for (name in listOf("debugCompileClasspath", "debugRuntimeClasspath", "releaseCompileClasspath", "releaseRuntimeClasspath")) {
            val selected = configurations.getByName(name).incoming.resolutionResult.allComponents
                .mapNotNull { it.moduleVersion }
            val shared = selected.filter { it.group == "dev.n2k02" && it.name in setOf("theme", "updater") }
                .associate { it.name to it.version }
            check(shared == mapOf("theme" to themeVersion, "updater" to "0.1.0-exp-f5b2db900457")) {
                "$name resolved shared packages $shared; expected published theme $themeVersion and updater 0.1.0-exp-f5b2db900457."
            }
            val versions = selected.filter { it.group == "androidx.compose.material3" && it.name in setOf("material3", "material3-android") }
            check(versions.any { it.name == "material3" } && versions.all { it.version == expected }) {
                "$name resolved Material3 $versions; expected $expected. Review expressive ABI before changing the pin."
            }
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn(verifyComposeMaterial3RuntimeAbi)
}

// Immutable artifacts verified by the shared updater/core publication and independent readback.
// Check original AAR bytes, not an AGP-transformed classes JAR, and enforce the resolved runtime graph.
val verifiedThemeSha256 = "dcb9757972cdc9c35683446157456371b9269a3ceb307e1c4f830e2b3878b812"
val verifiedUpdaterVersion = "0.1.0-exp-f5b2db900457"
val verifiedUpdaterSha256 = "c0e408f754269ff56a32f541b53ec6b8178c3f95a1398bb4c5550e55590b6fa4"
val verifiedNetworkCoreVersion = "0.1.0-exp-0da0bf8b156e"
val verifiedNetworkCoreSha256 = "274d5549e4918b3be87618b368bcd51a68c9b189e5e4a87ead7b5eaf1c52bcb7"
val verifySharedUpdateArtifacts = tasks.register("verifySharedUpdateArtifacts") {
    group = "verification"
    doLast {
        val pins = listOf(
            Triple("theme", themeVersion, verifiedThemeSha256),
            Triple("updater", verifiedUpdaterVersion, verifiedUpdaterSha256),
            Triple("networkcore", verifiedNetworkCoreVersion, verifiedNetworkCoreSha256),
        )
        for ((artifact, version, expectedSha) in pins) {
            val dep = dependencies.create("dev.n2k02:$artifact:$version@aar")
            val file = configurations.detachedConfiguration(dep).apply { isTransitive = false }.singleFile
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(actualSha == expectedSha) { "dev.n2k02:$artifact:$version AAR checksum mismatch" }
            logger.lifecycle("Verified original AAR dev.n2k02:$artifact:$version SHA-256 $actualSha")
        }
        // NetworkCore is an updater implementation dependency: runtime presence is mandatory,
        // it is not required to leak into the consumer compile API.
        for (name in listOf("debugRuntimeClasspath", "releaseRuntimeClasspath")) {
            val selected = configurations.getByName(name).incoming.resolutionResult.allComponents
                .mapNotNull { it.moduleVersion }.filter { it.group == "dev.n2k02" }
            for ((artifact, version, _) in pins) {
                val versions = selected.filter { it.name == artifact }.map { it.version }.distinct()
                check(versions == listOf(version)) { "$name resolved unverified dev.n2k02:$artifact $versions" }
            }
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn(verifySharedUpdateArtifacts)
}

// Build our own bounded Rust module for each existing Android ABI. No prebuilt binaries are checked in.
val buildNativeApp by tasks.registering(Exec::class) {
    val source = rootProject.layout.projectDirectory.dir("native")
    val destination = layout.buildDirectory.dir("generated/nativeAppJni")
    workingDir(source.asFile)
    inputs.files(fileTree(source.asFile) { include("src/**", "Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "build-android.sh", "jni.c") })
    outputs.dir(destination)
    commandLine("bash", source.file("build-android.sh").asFile.absolutePath, destination.get().asFile.absolutePath)
}
tasks.matching { it.name == "preBuild" || it.name.matches(Regex("merge.*JniLibFolders")) }.configureEach {
    dependsOn(buildNativeApp)
}

// Hosted Linux unit tests must execute the real native module rather than only its fallback.
if (System.getProperty("os.name").startsWith("Linux")) {
    val hostNativeOutput = layout.buildDirectory.dir("generated/nativeHostTest")
    val buildHostNativeApp by tasks.registering(Exec::class) {
        dependsOn(buildNativeApp)
        val source = rootProject.layout.projectDirectory.dir("native")
        inputs.files(fileTree(source.asFile) { include("src/**", "Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "test-host.sh", "jni.c") })
        outputs.dir(hostNativeOutput)
        commandLine("bash", source.file("test-host.sh").asFile.absolutePath, hostNativeOutput.get().asFile.absolutePath)
    }
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        dependsOn(buildHostNativeApp)
        systemProperty("java.library.path", hostNativeOutput.get().asFile.absolutePath)
        systemProperty("n2k02.native.required", "true")
    }
}
