package com.rockybukake.proxmarkfield.core.pm3

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

@Serializable
data class ResourceMarker(
    val commit: String = "",
    val version: String = "",
    val installedAt: Long = 0L,
    val fileCount: Int = 0,
    val releaseTag: String = "",
    val asset: String = "",
)

data class ResourceStatus(
    val installed: Boolean = false,
    val path: String = "",
    val expectedCommit: String = "e28401f24736",
    val installedCommit: String? = null,
    val version: String? = null,
    val fileCount: Int = 0,
)

data class ReleaseSummary(
    val tag: String,
    val assetName: String,
    val assetSize: Long,
    val downloadUrl: String,
    val htmlUrl: String,
)

data class ResourcesState(
    val status: ResourceStatus = ResourceStatus(),
    val release: ReleaseSummary? = null,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val progressPercent: Int = 0,
    val stage: String = "",
    val error: String? = null,
)

class ResourcesManager(
    context: Context,
) {
    companion object {
        private const val API_RELEASES =
            "https://api.github.com/repos/xianglin1998/tauri-plugin-proxmark3/releases?per_page=20"
        private const val MARKER_FILE = ".pm3-resources.json"
        private val RESOURCE_DIRS = listOf("cmdscripts", "dictionaries", "lualibs", "luascripts", "pyscripts", "resources")
    }

    val pm3Dir: File = File(context.filesDir, ".proxmark3").apply { mkdirs() }
    private val cacheDir: File = File(context.cacheDir, "pm3-res").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(ResourcesState())
    val state: StateFlow<ResourcesState> = _state.asStateFlow()

    fun refreshStatus(clientVersion: String = "") {
        val expected = Regex("g([0-9a-f]{7,40})", RegexOption.IGNORE_CASE).find(clientVersion)?.groupValues?.get(1)
            ?: _state.value.status.expectedCommit
        val markerFile = File(pm3Dir, MARKER_FILE)
        val marker = if (markerFile.isFile) {
            runCatching { json.decodeFromString<ResourceMarker>(markerFile.readText()) }.getOrNull()
        } else null
        val hasDict = File(pm3Dir, "dictionaries/mfc_default_keys.dic").isFile
        val count = RESOURCE_DIRS.sumOf { dirName ->
            val dir = File(pm3Dir, dirName)
            if (dir.isDirectory) dir.walkTopDown().count { it.isFile } else 0
        }
        val status = ResourceStatus(
            installed = marker != null || hasDict || count > 50,
            path = pm3Dir.absolutePath,
            expectedCommit = expected,
            installedCommit = marker?.commit,
            version = marker?.version,
            fileCount = if (count > 0) count else (marker?.fileCount ?: 0),
        )
        _state.value = _state.value.copy(status = status)
    }

    suspend fun checkForRelease() = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(checking = true, error = null)
        try {
            val conn = (URL(API_RELEASES).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Proxmark-Field/0.2")
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (code !in 200..299) throw IllegalStateException("GitHub API returned HTTP $code")

            val arr = json.parseToJsonElement(body) as? JsonArray
                ?: throw IllegalStateException("Invalid release list response")
            var chosen: ReleaseSummary? = null
            for (elem in arr) {
                val obj = elem as? JsonObject ?: continue
                if (obj["draft"]?.jsonPrimitive?.contentOrNull == "true") continue
                val assets = obj["assets"] as? JsonArray ?: continue
                val zipAsset = assets.mapNotNull { it as? JsonObject }.firstOrNull { asset ->
                    val name = asset["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    name.endsWith(".zip", ignoreCase = true) &&
                        (name.contains("resources", ignoreCase = true) || name.contains("pm3", ignoreCase = true))
                } ?: assets.mapNotNull { it as? JsonObject }.firstOrNull { asset ->
                    asset["name"]?.jsonPrimitive?.contentOrNull.orEmpty().endsWith(".zip", ignoreCase = true)
                }
                if (zipAsset != null) {
                    chosen = ReleaseSummary(
                        tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        assetName = zipAsset["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        assetSize = zipAsset["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                        downloadUrl = zipAsset["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                    break
                }
            }
            _state.value = _state.value.copy(release = chosen, checking = false)
        } catch (err: Exception) {
            _state.value = _state.value.copy(checking = false, error = err.message ?: "Failed to check releases")
        }
    }

    suspend fun installRelease() = withContext(Dispatchers.IO) {
        val rel = _state.value.release ?: run {
            checkForRelease()
            _state.value.release
        } ?: throw IllegalStateException("No matching release asset found")

        val tempZip = File(cacheDir, "resources.zip")
        _state.value = _state.value.copy(
            downloading = true,
            progressPercent = 0,
            stage = "Downloading ${rel.assetName}...",
            error = null,
        )
        try {
            val conn = (URL(rel.downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Proxmark-Field/0.2")
            }
            val total = conn.contentLengthLong.coerceAtLeast(rel.assetSize)
            var downloaded = 0L
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(tempZip).use { output ->
                    val buf = ByteArray(16_384)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                        _state.value = _state.value.copy(progressPercent = pct)
                    }
                }
            }
            conn.disconnect()

            _state.value = _state.value.copy(stage = "Extracting resources...", progressPercent = 100)
            val canonRoot = pm3Dir.canonicalFile
            var fileCount = 0
            ZipInputStream(tempZip.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val normName = entry.name.replace('\\', '/').trimStart('/')
                    val mapped = stripPrefixIfResourceRoot(normName)
                    if (mapped != null) {
                        val dest = File(pm3Dir, mapped).canonicalFile
                        if (!dest.path.startsWith(canonRoot.path + File.separator)) {
                            throw SecurityException("Blocked invalid zip path: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            dest.mkdirs()
                        } else {
                            dest.parentFile?.mkdirs()
                            FileOutputStream(dest).use { out -> zis.copyTo(out) }
                            fileCount++
                        }
                    }
                    zis.closeEntry()
                }
            }

            val marker = ResourceMarker(
                commit = _state.value.status.expectedCommit,
                version = rel.tag,
                installedAt = System.currentTimeMillis() / 1000L,
                fileCount = fileCount,
                releaseTag = rel.tag,
                asset = rel.assetName,
            )
            File(pm3Dir, MARKER_FILE).writeText(json.encodeToString(ResourceMarker.serializer(), marker))
            refreshStatus()
            _state.value = _state.value.copy(downloading = false, stage = "Complete")
        } catch (err: Exception) {
            _state.value = _state.value.copy(downloading = false, error = err.message ?: "Failed to install resources")
        } finally {
            tempZip.delete()
        }
    }

    private fun stripPrefixIfResourceRoot(name: String): String? {
        if (name.isEmpty()) return null
        val segments = name.split('/').filter { it.isNotEmpty() }
        val idx = segments.indexOfFirst { it in RESOURCE_DIRS }
        if (idx == -1) return null
        return segments.drop(idx).joinToString("/")
    }
}
