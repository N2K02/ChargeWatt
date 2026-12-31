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
            if (version == "0.1.0-exp-a75ac468a5bf") return@all true
            val parts = version.split('.').mapNotNull { it.toIntOrNull() }
            parts.size == 3 && Regex("""\d+\.\d+\.\d+""").matches(version) &&
                (parts[0] > 0 || parts[1] > 1 || (parts[1] == 1 && parts[2] >= 39))
        }
    }

    @Test fun projectUsesOnePinnedCompactUpdater() {
        val gradle = projectFile("app/build.gradle.kts").readText()
        assertTrue("Use one pinned compatible updater", usesCompactUpdater(gradle))
        assertTrue(gradle.contains("f3377ae899420df89815a68bd5febd8afcdb9c44ee3825d44e728d3f9254cbb1"))
        assertTrue(gradle.contains("274d5549e4918b3be87618b368bcd51a68c9b189e5e4a87ead7b5eaf1c52bcb7"))
    }

    @Test fun compactBaselineAcceptsLaterNumericVersionsButNotLegacyOrDynamicVersions() {
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.39\")"))
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.49\")"))
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.2.0\")"))
        assertTrue(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.0-exp-a75ac468a5bf\")"))
        assertFalse(usesCompactUpdater("implementation(\"dev.n2k02:updater:0.1.0-exp-000000000000\")"))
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
