package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.GithubAssetDto
import com.ahmadelmacho.nida.core.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun semVerComparisonHandlesPrefixesAndPrereleases() {
        assertTrue(UpdateChecker.isNewerVersion("0.1.0", "0.2.0"))
        assertTrue(UpdateChecker.isNewerVersion("0.1.0", "v0.1.1"))
        assertTrue(UpdateChecker.isNewerVersion("0.2.0-beta.1", "0.2.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.0", "0.2.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.0", "0.1.9"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.0", "0.2.0-rc.1"))
        assertFalse(UpdateChecker.isNewerVersion("0.1.0", "not-a-version"))
    }

    @Test
    fun apkAssetPickerAcceptsOnlyVerifiedGithubReleaseApk() {
        val assets = listOf(
            GithubAssetDto(
                name = "Nida_0.2.0_x64-setup.exe",
                browserDownloadUrl = "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/Nida_0.2.0_x64-setup.exe",
                size = 11_000_000L
            ),
            GithubAssetDto(
                name = "Nida-Android.apk",
                browserDownloadUrl = "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/Nida-Android.apk",
                size = 10_500_000L
            )
        )
        assertEquals("Nida-Android.apk", UpdateChecker.pickApkAsset(assets)?.name)

        val untrusted = listOf(
            GithubAssetDto(
                name = "Nida-Android.apk",
                browserDownloadUrl = "https://evil.example.com/Nida-Android.apk",
                size = 1_000L
            )
        )
        assertNull(UpdateChecker.pickApkAsset(untrusted))
    }
}
