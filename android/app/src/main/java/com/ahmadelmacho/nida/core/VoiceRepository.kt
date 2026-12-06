package com.ahmadelmacho.nida.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CustomVoice
import com.ahmadelmacho.nida.model.VoiceCatalogEntryRaw
import com.ahmadelmacho.nida.model.VoiceCatalogItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

class VoiceRepository(context: Context) {
    private val app = context.applicationContext
    private val voicesDir = File(app.filesDir, "voices")
    private val customDir = File(voicesDir, "custom")

    val catalog: List<VoiceCatalogEntryRaw> by lazy {
        runCatching {
            app.assets.open("voices.json").use { stream ->
                SettingsStore.json.decodeFromString<List<VoiceCatalogEntryRaw>>(
                    stream.readBytes().toString(Charsets.UTF_8)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun listVoices(settings: AppSettings): List<VoiceCatalogItem> {
        val listed = catalog.map { entry ->
            val local = if (entry.bundled) null else File(voicesDir, entry.filename).takeIf { it.isFile }
            VoiceCatalogItem(
                id = entry.id,
                name = entry.name,
                origin = entry.origin,
                kind = entry.kind,
                bundled = entry.bundled,
                downloaded = entry.bundled || local != null,
                custom = false,
                sizeKb = entry.sizeKb,
                assetName = if (entry.bundled) "$ASSET_DIR/${entry.filename}" else null,
                localPath = local?.path
            )
        }
        val custom = settings.customVoices.map { voice ->
            val local = File(voice.filePath).takeIf { it.isFile && isInside(customDir, it) }
            VoiceCatalogItem(
                id = voice.id,
                name = voice.name,
                origin = "Custom",
                kind = voice.kind,
                bundled = false,
                downloaded = local != null,
                custom = true,
                sizeKb = ((local?.length() ?: 0L) / 1024L).toInt(),
                assetName = null,
                localPath = local?.path
            )
        }
        return listed + custom
    }

    fun resolve(voiceId: String, settings: AppSettings): VoiceCatalogItem? =
        listVoices(settings).firstOrNull { it.id == voiceId && (it.assetName != null || it.localPath != null) }

    fun resolveOrDefault(voiceId: String, defaultId: String, settings: AppSettings): VoiceCatalogItem? =
        resolve(voiceId, settings) ?: resolve(defaultId, settings)

    suspend fun downloadVoice(voiceId: String, onProgress: (Int) -> Unit): Unit = withContext(Dispatchers.IO) {
        val entry = catalog.firstOrNull { it.id == voiceId } ?: throw IOException("Unknown voice")
        val url = entry.url
        if (entry.bundled || url == null) {
            throw IOException("This voice is already included")
        }
        if (!url.startsWith("https://")) {
            throw IOException("Only secure downloads are allowed")
        }
        val target = File(voicesDir, entry.filename)
        requireInside(voicesDir, target)
        if (!inFlight.add(voiceId)) {
            throw IOException("This voice is already downloading")
        }
        val temp = File(voicesDir, "${entry.filename}.${AtomicFile.uniqueTag()}.part")
        var connection: HttpURLConnection? = null
        try {
            ensureDir(voicesDir)
            onProgress(0)
            val opened = URI(url).toASCIIString().let { java.net.URL(it).openConnection() as HttpURLConnection }
            connection = opened
            opened.connectTimeout = CONNECT_TIMEOUT_MS
            opened.readTimeout = READ_TIMEOUT_MS
            opened.instanceFollowRedirects = true
            opened.setRequestProperty("User-Agent", "Nida")
            if (opened.responseCode !in 200..299) {
                throw IOException("The download failed with status ${opened.responseCode}")
            }
            if (opened.url.protocol != "https") {
                throw IOException("Only secure downloads are allowed")
            }
            val total = opened.contentLengthLong
            if (total > MAX_VOICE_BYTES) {
                throw IOException("The file is larger than 50 MB")
            }
            opened.inputStream.use { input ->
                copyCapped(input, temp) { copied ->
                    ensureActive()
                    if (total > 0) {
                        onProgress((copied * 100 / total).toInt().coerceIn(0, 99))
                    }
                }
            }
            if (temp.length() == 0L) {
                throw IOException("The download was empty")
            }
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            onProgress(100)
        } finally {
            temp.delete()
            connection?.disconnect()
            inFlight.remove(voiceId)
        }
    }

    fun importCustomVoice(uri: Uri, name: String, kind: String): CustomVoice {
        if (kind !in VOICE_KINDS) {
            throw IOException("The voice kind must be regular, fajr or dua")
        }
        val displayName = displayNameOf(uri)
        val extension = listOfNotNull(
            displayName?.substringAfterLast('.', "")?.lowercase(),
            MimeTypeMap.getSingleton().getExtensionFromMimeType(app.contentResolver.getType(uri))?.lowercase()
        ).firstOrNull { it in VOICE_EXTENSIONS }
            ?: throw IOException("Only MP3, WAV, OGG, FLAC, M4A and AAC files can be imported")
        ensureDir(customDir)
        val id = "custom_${AtomicFile.uniqueTag().replace('.', '_')}"
        val target = File(customDir, "$id.$extension")
        requireInside(customDir, target)
        val temp = File(customDir, "$id.part")
        try {
            val input = app.contentResolver.openInputStream(uri) ?: throw IOException("Could not open the file")
            input.use { copyCapped(it, temp) {} }
            if (temp.length() == 0L) {
                throw IOException("The file is empty")
            }
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } finally {
            temp.delete()
        }
        val label = name.trim().ifEmpty { displayName?.substringBeforeLast('.')?.trim().orEmpty() }
            .ifEmpty { "Custom voice" }
        return CustomVoice(id = id, name = label.take(80), kind = kind, filePath = target.path)
    }

    fun deleteVoice(voiceId: String, settings: AppSettings): AppSettings {
        val custom = settings.customVoices.firstOrNull { it.id == voiceId }
        if (custom != null) {
            removeInside(customDir, File(custom.filePath))
        } else {
            val entry = catalog.firstOrNull { it.id == voiceId } ?: throw IOException("Unknown voice")
            if (entry.bundled) {
                throw IOException("Included voices cannot be deleted")
            }
            removeInside(voicesDir, File(voicesDir, entry.filename))
        }
        val defaults = AppSettings()
        return settings.copy(
            customVoices = settings.customVoices.filterNot { it.id == voiceId },
            regularVoiceId = if (settings.regularVoiceId == voiceId) defaults.regularVoiceId else settings.regularVoiceId,
            fajrVoiceId = if (settings.fajrVoiceId == voiceId) defaults.fajrVoiceId else settings.fajrVoiceId,
            duaVoiceId = if (settings.duaVoiceId == voiceId) defaults.duaVoiceId else settings.duaVoiceId
        )
    }

    private fun displayNameOf(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun copyCapped(input: InputStream, target: File, onCopied: (Long) -> Unit) {
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(BUFFER_BYTES)
            var copied = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) {
                    break
                }
                copied += read
                if (copied > MAX_VOICE_BYTES) {
                    throw IOException("The file is larger than 50 MB")
                }
                output.write(buffer, 0, read)
                onCopied(copied)
            }
            output.fd.sync()
        }
    }

    companion object {
        const val DEFAULT_REGULAR_VOICE = "abdul_basit"
        const val DEFAULT_FAJR_VOICE = "kuwait_fajr"
        const val DEFAULT_DUA_VOICE = "dua_after_adhan"
        const val MAX_VOICE_BYTES = 50L * 1024L * 1024L
        private const val ASSET_DIR = "audio"
        private const val BUFFER_BYTES = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private val VOICE_KINDS = setOf("regular", "fajr", "dua")
        private val VOICE_EXTENSIONS = setOf("mp3", "wav", "ogg", "flac", "m4a", "aac")
        private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

        private fun ensureDir(dir: File) {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
                throw IOException("Could not create the voices folder")
            }
        }

        internal fun isInside(dir: File, file: File): Boolean {
            val root = dir.canonicalFile.toPath()
            val path = file.canonicalFile.toPath()
            return path != root && path.startsWith(root)
        }

        private fun requireInside(dir: File, file: File) {
            if (!isInside(dir, file)) {
                throw IOException("The file is outside the voices folder")
            }
        }

        private fun removeInside(dir: File, file: File) {
            if (!isInside(dir, file) || file.canonicalFile.parentFile != dir.canonicalFile) {
                return
            }
            if (file.isFile && !file.delete()) {
                throw IOException("Could not delete the voice file")
            }
        }
    }
}
