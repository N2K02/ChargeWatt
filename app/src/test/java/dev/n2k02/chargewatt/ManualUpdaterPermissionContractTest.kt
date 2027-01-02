package dev.n2k02.chargewatt

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class ManualUpdaterPermissionContractTest {
    @Test fun noObsoleteNotificationBaselineAndAutomaticInstallationStaysUnconfigured() {
        val app = listOf(File("app"), File(".")).first { File(it, "src/main/AndroidManifest.xml").isFile }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(app, "lint-baseline.xml"))
        val issues = doc.getElementsByTagName("issue")
        assertEquals(0, issues.length)
        assertFalse(File(app, "build.gradle.kts").readText().contains("baseline = file"))
        val manifest = File(app, "src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:name=\"android.permission.POST_NOTIFICATIONS\" tools:node=\"remove\""))
        val callers = File(app, "src/main/java").walkTopDown().filter { it.isFile && it.extension in setOf("kt","java") }
            .filter { it.readText().contains(".configureAutoInstall(") }.toList()
        assertTrue("Automatic installation requires a separately proven host admission lease", callers.isEmpty())
    }
}
