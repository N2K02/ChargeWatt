package dev.n2k02.chargewatt

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keep the compact shared updater and its hosted entry point. */
class UpdaterVersionContractTest {
    private fun projectFile(path: String): File = listOf(
        File(path),
        File("../$path"),
    ).firstOrNull { it.isFile } ?: error("Project file not found: $path")

    private fun usesCompactUpdater(gradle: String): Boolean {
        val versions = Regex("""\bimplementation\s*\(\s*"dev\.n2k02:updater:([^"]+)"\s*\)""")
            .findAll(gradle).map { it.groupValues[1] }.toList()
        return versions.size == 1 && versions.all { version ->
            if (version == "0.1.0-exp-3de2e7f2c331") return@all true
            val parts = version.split('.').mapNotNull { it.toIntOrNull() }
            parts.size == 3 && Regex("""\d+\.\d+\.\d+""").matches(version) &&
                (parts[0] > 0 || parts[1] > 1 || (parts[1] == 1 && parts[2] >= 39))
        }
    }

    @Test fun projectUsesOnePinnedCompactUpdater() {
        val gradle = projectFile("app/build.gradle.kts").readText()
        assertTrue("Use one pinned compatible updater", usesCompactUpdater(gradle))
        assertTrue(gradle.contains("e43e422e92539bf870eb2dd0bd4e2c20a121e082e5e4bb79f49e06c5e6b4451f"))
        assertTrue(gradle.contains("298842d3409e41eabb88a9b21e39bf59fed641d81588f48f4f8a75f93d39d8ed"))
    }

    @Test fun compactBaselineAcceptsLaterNumericVersionsButNotLegacyOrDynamicVersions() {
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.39\")"))
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.49\")"))
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.2.0\")"))
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.0-exp-3de2e7f2c331\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.0-exp-000000000000\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.0-exp-11a68d0c2f74\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.38\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.+\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.49-rc1\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.49\") implementation(\"dev.n2k02:updater:0.1.39\")"))
    }

    @Test fun hostOwnsTheUpdatePageTitle() {
        val main = projectFile("app/src/main/java/dev/n2k02/chargewatt/MainActivity.kt").readText()
        assertTrue("Keep the embedded updater screen", main.contains("N2K02UpdateScreen("))
        assertTrue("Use the app's updater controller", main.contains("controller = ChargeWattUpdater.controller"))
        assertTrue("Use the matching experimental toggle", main.contains("onExperimentalEnabledChange = ChargeWattUpdater::setExperimentalEnabled"))
        assertFalse("No duplicate updater title bar", main.contains("N2K02UpdateTitle("))
    }

    @Test fun updaterKeepsTheAppReleaseRepositoryAndInstalledCode() {
        val updater = projectFile("app/src/main/java/dev/n2k02/chargewatt/ChargeWattUpdater.kt").readText()
        assertTrue(updater.contains("repository = \"N2K02/ChargeWatt\""))
        assertTrue(updater.contains("packageName = app.packageName"))
        assertTrue(updater.contains("installedVersionCode = versionCode()"))
        assertTrue(updater.contains("info.longVersionCode"))
        assertTrue(updater.contains("experimentalEnabled = experimentalEnabled.value"))
        assertFalse(updater.contains("PublishedUpdateSource("))
    }
}
