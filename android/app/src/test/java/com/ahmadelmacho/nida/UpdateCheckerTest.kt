package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.GithubAssetDto
import com.ahmadelmacho.nida.core.SecretBox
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

    @Test
    fun checksumsAssetPickerAcceptsOnlyVerifiedSha256SumsTxt() {
        val valid = listOf(
            GithubAssetDto(
                name = "Nida-android-v0.2.0.apk",
                browserDownloadUrl = "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/Nida-android-v0.2.0.apk",
                size = 10_500_000L
            ),
            GithubAssetDto(
                name = "SHA256SUMS.txt",
                browserDownloadUrl = "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/SHA256SUMS.txt",
                size = 256L
            )
        )
        assertEquals("SHA256SUMS.txt", UpdateChecker.pickChecksumsAsset(valid)?.name)

        val untrusted = listOf(
            GithubAssetDto(
                name = "SHA256SUMS.txt",
                browserDownloadUrl = "https://evil.example.com/SHA256SUMS.txt",
                size = 256L
            )
        )
        assertNull(UpdateChecker.pickChecksumsAsset(untrusted))
    }

    @Test
    fun parseSha256ForAssetHandlesStandardFormatsAndRejectsInvalidEntries() {
        val validHash = "a".repeat(64)
        val upperHash = "ABCDEF0123456789".repeat(4)
        val otherHash = "b".repeat(64)
        val checksums = listOf(
            "\uFEFF# Release checksums",
            "",
            "$otherHash  Nida-android-v0.2.0.apk.sig",
            "$validHash  Nida-android-v0.2.0.apk",
            "$upperHash *./Nida-Android.apk",
            "${"c".repeat(64)}\trelease/Nida-tab.apk",
            "${"d".repeat(63)}  Nida-short.apk",
            "${"e".repeat(65)}  Nida-long.apk",
            "${"g".repeat(64)}  Nida-nonhex.apk"
        ).joinToString("\r\n")

        assertEquals(validHash, UpdateChecker.parseSha256ForAsset(checksums, "Nida-android-v0.2.0.apk"))
        assertEquals(upperHash.lowercase(), UpdateChecker.parseSha256ForAsset(checksums, "Nida-Android.apk"))
        assertEquals("c".repeat(64), UpdateChecker.parseSha256ForAsset(checksums, "Nida-tab.apk"))
        assertNull(UpdateChecker.parseSha256ForAsset(checksums, "Nida-short.apk"))
        assertNull(UpdateChecker.parseSha256ForAsset(checksums, "Nida-long.apk"))
        assertNull(UpdateChecker.parseSha256ForAsset(checksums, "Nida-nonhex.apk"))
        assertNull(UpdateChecker.parseSha256ForAsset(checksums, "Missing.apk"))
        assertNull(UpdateChecker.parseSha256ForAsset(checksums, ""))
    }

    @Test
    fun secretBoxParseEnvelopeValidatesFormatStrictly() {
        val parsed = SecretBox.parseEnvelope("enc:v1:AQIDBAUGBwgJCgsM:dGVzdGNpcGhlcg==")
        assertEquals("AQIDBAUGBwgJCgsM" to "dGVzdGNpcGhlcg==", parsed)

        assertNull(SecretBox.parseEnvelope(""))
        assertNull(SecretBox.parseEnvelope("{\"session\":null}"))
        assertNull(SecretBox.parseEnvelope("enc:v2:AQIDBAUGBwgJCgsM:dGVzdGNpcGhlcg=="))
        assertNull(SecretBox.parseEnvelope("enc:v1:"))
        assertNull(SecretBox.parseEnvelope("enc:v1::dGVzdGNpcGhlcg=="))
        assertNull(SecretBox.parseEnvelope("enc:v1:AQIDBAUGBwgJCgsM:"))
        assertNull(SecretBox.parseEnvelope("enc:v1:AQIDBAUGBwgJCgsM:dGVzdA==:extra"))
        assertNull(SecretBox.parseEnvelope("enc:v1:bad iv:dGVzdA=="))
        assertNull(SecretBox.parseEnvelope("enc:v1:AQID:bad===padding"))
        assertNull(SecretBox.decrypt("{\"session\":null}"))
        assertNull(SecretBox.decrypt("enc:v1:AQIDBAUGBwgJCgsM:dGVzdGNpcGhlcg=="))
        assertEquals("{\"ok\":true}", SecretBox.encrypt("{\"ok\":true}"))
    }
}
