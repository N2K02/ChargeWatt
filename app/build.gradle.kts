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
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("dev.n2k02:theme:0.1.21")
    implementation("dev.n2k02:updater:0.1.54")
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
        check(modules["theme"] == "0.1.21" && modules["updater"] == "0.1.54") {
            "Use approved theme 0.1.21 and updater 0.1.54"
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
            check(shared == mapOf("theme" to "0.1.21", "updater" to "0.1.54")) {
                "$name resolved shared packages $shared; expected published theme 0.1.21 and updater 0.1.54."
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
