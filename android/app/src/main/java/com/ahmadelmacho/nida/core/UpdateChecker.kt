package com.ahmadelmacho.nida.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val available: Boolean,
    val currentVersion: String,
    val latestVersion: String?,
    val notes: String?,
    val releaseUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long?
)

data class UpdateUiState(
    val checking: Boolean = false,
    val info: UpdateInfo? = null,
    val downloading: Boolean = false,
    val downloadPercent: Int? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val error: String? = null
)

@Serializable
internal data class GithubReleaseDto(
    @SerialName("tag_name") val tagName: String,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<GithubAssetDto> = emptyList()
)

@Serializable
internal data class GithubAssetDto(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long? = null
)

object UpdateChecker {
    private const val RELEASE_API = "https://api.github.com/repos/Ahmadelmacho/nida/releases/latest"
    const val RELEASES_PAGE = "https://github.com/Ahmadelmacho/nida/releases/latest"
    private const val DOWNLOAD_PREFIX = "https://github.com/Ahmadelmacho/nida/releases/download/"
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private const val PROGRESS_STEP_MS = 100L

    private val json = Json { ignoreUnknownKeys = true }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    internal data class SemVer(
        val major: Long,
        val minor: Long,
        val patch: Long,
        val prerelease: Boolean
    )

    internal fun parseSemVer(raw: String): SemVer? {
        val cleaned = raw.trim().trimStart('v', 'V')
        val dashIndex = cleaned.indexOf('-')
        val prerelease = dashIndex >= 0
        val core = (if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned).substringBefore('+')
        val parts = core.split('.')
        if (parts.isEmpty() || parts.size > 3) {
            return null
        }
        val major = parts[0].toLongOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        val patch = parts.getOrNull(2)?.toLongOrNull() ?: 0L
        return SemVer(major, minor, patch, prerelease)
    }

    fun isNewerVersion(current: String, candidate: String): Boolean {
        val cur = parseSemVer(current) ?: return false
        val cand = parseSemVer(candidate) ?: return false
        if (cand.major != cur.major) return cand.major > cur.major
        if (cand.minor != cur.minor) return cand.minor > cur.minor
        if (cand.patch != cur.patch) return cand.patch > cur.patch
        return cur.prerelease && !cand.prerelease
    }

    fun normalizeVersion(raw: String): String = raw.trim().trimStart('v', 'V')

    fun isVerifiedApkUrl(url: String): Boolean =
        url.startsWith(DOWNLOAD_PREFIX) && !url.contains("..") && !url.contains('\\')

    internal fun pickApkAsset(assets: List<GithubAssetDto>): GithubAssetDto? =
        assets.firstOrNull { asset ->
            asset.name.lowercase().endsWith(".apk") &&
                !asset.name.contains('/') &&
                !asset.name.contains('\\') &&
                isVerifiedApkUrl(asset.browserDownloadUrl)
        }

    suspend fun checkForUpdate(currentVersion: String): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Nida-Android/$currentVersion")
                .build()
            client.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@runCatching UpdateInfo(
                        available = false,
                        currentVersion = currentVersion,
                        latestVersion = currentVersion,
                        notes = null,
                        releaseUrl = RELEASES_PAGE,
                        apkDownloadUrl = null,
                        apkSizeBytes = null
                    )
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("Update check failed (${response.code}). Try again later.")
                }
                val bodyText = response.body?.string()
                    ?: throw IllegalStateException("Empty response from GitHub.")
                val release = json.decodeFromString<GithubReleaseDto>(bodyText)
                val latest = normalizeVersion(release.tagName)
                val available = isNewerVersion(currentVersion, latest)
                val asset = if (available) pickApkAsset(release.assets) else null
                val releaseUrl = release.htmlUrl
                    ?.takeIf { it.startsWith("https://github.com/Ahmadelmacho/nida") }
                    ?: RELEASES_PAGE
                UpdateInfo(
                    available = available,
                    currentVersion = currentVersion,
                    latestVersion = latest,
                    notes = if (available) release.body?.trim()?.takeIf { it.isNotEmpty() } else null,
                    releaseUrl = releaseUrl,
                    apkDownloadUrl = asset?.browserDownloadUrl,
                    apkSizeBytes = asset?.size
                )
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        version: String,
        currentVersion: String,
        onProgress: (downloaded: Long, total: Long?, percent: Int?) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(isVerifiedApkUrl(downloadUrl)) { "Unverified update download address." }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
            val safeVersion = version.filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
                .take(32)
                .ifEmpty { "latest" }
            val partFile = File(dir, "Nida-$safeVersion.apk.part")
            val targetFile = File(dir, "Nida-$safeVersion.apk")

            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "Nida-Android/$currentVersion")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed (${response.code}).")
                }
                val body = response.body ?: throw IllegalStateException("Empty update download.")
                val total = body.contentLength().takeIf { it > 0L }
                if (total != null && total > MAX_APK_BYTES) {
                    throw IllegalStateException("The update package is larger than expected.")
                }
                var downloaded = 0L
                var lastEmit = 0L
                val buffer = ByteArray(16 * 1024)
                try {
                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                downloaded += read
                                if (downloaded > MAX_APK_BYTES) {
                                    throw IllegalStateException("The update package exceeded the size limit.")
                                }
                                output.write(buffer, 0, read)
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= PROGRESS_STEP_MS) {
                                    val pct = total?.let { ((downloaded * 100L) / it).toInt().coerceIn(0, 100) }
                                    onProgress(downloaded, total, pct)
                                    lastEmit = now
                                }
                            }
                            output.flush()
                        }
                    }
                } catch (error: Exception) {
                    runCatching { partFile.delete() }
                    throw error
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!partFile.renameTo(targetFile)) {
                    runCatching { partFile.delete() }
                    throw IllegalStateException("Could not prepare downloaded update.")
                }
                onProgress(downloaded, total ?: downloaded, 100)
                targetFile
            }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installApkIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updateprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        if (bytes < 1024L * 1024L) return "${bytes / 1024L} KB"
        return String.format("%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
    }
}
