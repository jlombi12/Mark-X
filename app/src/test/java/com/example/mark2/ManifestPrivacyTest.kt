package com.example.mark2

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class ManifestPrivacyTest {

    private val bannedSdks = listOf(
        "firebase",
        "crashlytics",
        "amplitude",
        "mixpanel",
        "sentry",
        "appsflyer",
        "adjust"
    )

    @Test
    fun androidManifestDeclaresZeroBannedTelemetryOrAnalyticsSdks() {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        )
        val manifestFile = candidates.firstOrNull { it.exists() && it.isFile }
        assertTrue(
            "AndroidManifest.xml not found in ${candidates.map { it.absolutePath }}",
            manifestFile != null
        )

        val contentLower = manifestFile!!.readText().lowercase(Locale.US)
        val violations = bannedSdks.filter { sdk -> contentLower.contains(sdk) }
        assertTrue(
            "Banned telemetry/cloud-analytics SDK reference(s) detected in AndroidManifest.xml: $violations",
            violations.isEmpty()
        )
    }
}
