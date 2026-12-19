package com.rockybukake.proxmarkfield.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.rockybukake.proxmarkfield.core.parser.Band
import com.rockybukake.proxmarkfield.core.parser.CardDumpDetail
import com.rockybukake.proxmarkfield.core.parser.CardProtocol
import com.rockybukake.proxmarkfield.core.parser.CardSummary
import com.rockybukake.proxmarkfield.core.parser.DumpParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
data class SavedCard(
    val id: String,
    val name: String,
    val engagement: String = "",
    val notes: String = "",
    val savedAtMs: Long,
    val updatedAtMs: Long,
    val summary: CardSummary,
    val rawOutput: String? = null,
)

@Serializable
private data class CardsIndexPayload(
    val version: Int = 1,
    val cards: List<SavedCard> = emptyList(),
)

data class WorkspaceEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long,
)

class CardRepository(
    private val context: Context,
) {
    companion object {
        const val CARDS_INDEX_FILE = ".pm3-cards.json"
        private val HIDDEN_NAMES = setOf(CARDS_INDEX_FILE, ".pm3-resources.json")
    }

    val pm3Dir: File = File(context.filesDir, ".proxmark3").apply { mkdirs() }
    private val exportDir: File = File(context.cacheDir, "exports").apply { mkdirs() }
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private val _cards = MutableStateFlow<List<SavedCard>>(emptyList())
    val cards: StateFlow<List<SavedCard>> = _cards.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    fun defaultCardName(summary: CardSummary): String {
        val idPart = when {
            summary.fc != null && summary.cn != null -> "FC ${summary.fc} / CN ${summary.cn}"
            summary.uid.isNotBlank() -> summary.uid
            !summary.rawHex.isNullOrBlank() -> summary.rawHex
            else -> ""
        }
        return if (idPart.isNotEmpty()) "${summary.protocolLabel} $idPart" else summary.protocolLabel
    }

    suspend fun init() = withContext(Dispatchers.IO) {
        reloadInternal()
    }

    suspend fun syncWithWorkspace() = withContext(Dispatchers.IO) {
        reloadInternal()
    }

    private suspend fun reloadInternal() = mutex.withLock {
        val indexFile = File(pm3Dir, CARDS_INDEX_FILE)
        val indexed = if (indexFile.isFile) {
            runCatching { json.decodeFromString<CardsIndexPayload>(indexFile.readText()).cards }.getOrDefault(emptyList())
        } else emptyList()

        val byDump = indexed.mapNotNull { c -> c.summary.dumpFile?.let { normalizeRel(it) to c } }.toMap()
        val byKey = indexed.associateBy { identityKey(it.summary) }.toMutableMap()
        val merged = indexed.toMutableList()

        // Discover PM3 JSON dumps created directly in pm3Dir or dumps/
        val dumpCandidates = pm3Dir.walkTopDown()
            .maxDepth(3)
            .filter { f ->
                f.isFile && f.extension.equals("json", ignoreCase = true) && !f.name.startsWith(".pm3-")
            }
            .toList()

        var dirty = false
        for (file in dumpCandidates) {
            val rel = normalizeRel(file.relativeTo(pm3Dir).path)
            if (byDump.containsKey(rel)) continue
            val text = runCatching { file.readText() }.getOrNull() ?: continue
            val parsed = DumpParser.parseJsonDump(text, file.name)
            val detail = parsed.data ?: continue
            val summary = summaryFromDumpDetail(detail, rel)
            val idKey = identityKey(summary)
            val existing = byKey[idKey]
            val now = System.currentTimeMillis()
            if (existing != null) {
                val idx = merged.indexOfFirst { it.id == existing.id }
                if (idx >= 0 && existing.summary.dumpFile.isNullOrBlank()) {
                    val updated = existing.copy(updatedAtMs = now, summary = existing.summary.copy(dumpFile = rel))
                    merged[idx] = updated
                    byKey[idKey] = updated
                    dirty = true
                }
            } else {
                val created = SavedCard(
                    id = UUID.randomUUID().toString(),
                    name = defaultCardName(summary),
                    savedAtMs = file.lastModified().takeIf { it > 0 } ?: now,
                    updatedAtMs = now,
                    summary = summary,
                )
                merged += created
                byKey[idKey] = created
                dirty = true
            }
        }

        merged.sortByDescending { it.updatedAtMs }
        _cards.value = merged
        _loaded.value = true
        if (dirty) persistUnlocked(merged)
    }

    private fun identityKey(s: CardSummary): String =
        "${s.band.name}:${s.protocol.name}:${s.uid.ifBlank { s.rawHex ?: "" }.uppercase()}"

    private fun normalizeRel(path: String): String =
        path.replace('\\', '/').trimStart('/').removePrefix("./")

    private fun persistUnlocked(list: List<SavedCard>) {
        val payload = CardsIndexPayload(version = 1, cards = list)
        File(pm3Dir, CARDS_INDEX_FILE).writeText(json.encodeToString(CardsIndexPayload.serializer(), payload))
    }

    fun findBySummary(summary: CardSummary): SavedCard? {
        val key = identityKey(summary)
        return _cards.value.firstOrNull { identityKey(it.summary) == key }
    }

    suspend fun saveCard(
        summary: CardSummary,
        name: String? = null,
        engagement: String = "",
        notes: String = "",
        rawOutput: String? = null,
    ): SavedCard = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val list = _cards.value.toMutableList()
            val key = identityKey(summary)
            val existingIdx = list.indexOfFirst { identityKey(it.summary) == key }
            val resultCard = if (existingIdx >= 0) {
                val existing = list[existingIdx]
                val updated = existing.copy(
                    name = name?.takeIf { it.isNotBlank() } ?: existing.name,
                    engagement = engagement.ifBlank { existing.engagement },
                    notes = notes.ifBlank { existing.notes },
                    updatedAtMs = now,
                    summary = summary.copy(
                        dumpFile = summary.dumpFile ?: existing.summary.dumpFile,
                        keysFound = summary.keysFound ?: existing.summary.keysFound,
                        keysTotal = summary.keysTotal ?: existing.summary.keysTotal,
                    ),
                    rawOutput = rawOutput?.takeIf { it.isNotBlank() } ?: existing.rawOutput,
                )
                list[existingIdx] = updated
                updated
            } else {
                val created = SavedCard(
                    id = UUID.randomUUID().toString(),
                    name = name?.takeIf { it.isNotBlank() } ?: defaultCardName(summary),
                    engagement = engagement.trim(),
                    notes = notes,
                    savedAtMs = now,
                    updatedAtMs = now,
                    summary = summary,
                    rawOutput = rawOutput,
                )
                list.add(0, created)
                created
            }
            list.sortByDescending { it.updatedAtMs }
            _cards.value = list
            persistUnlocked(list)
            resultCard
        }
    }

    suspend fun updateCard(
        id: String,
        name: String,
        engagement: String,
        notes: String,
        summary: CardSummary? = null,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val list = _cards.value.toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return@withLock
            val cur = list[idx]
            list[idx] = cur.copy(
                name = name.trim().ifEmpty { cur.name },
                engagement = engagement.trim(),
                notes = notes,
                updatedAtMs = System.currentTimeMillis(),
                summary = summary ?: cur.summary,
            )
            list.sortByDescending { it.updatedAtMs }
            _cards.value = list
            persistUnlocked(list)
        }
    }

    suspend fun deleteCard(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val list = _cards.value.filterNot { it.id == id }
            _cards.value = list
            persistUnlocked(list)
        }
    }

    fun resolveWorkspaceFile(path: String): File {
        val candidate = if (path.startsWith("/")) File(path) else File(pm3Dir, normalizeRel(path))
        val canonRoot = pm3Dir.canonicalFile
        val canonTarget = candidate.canonicalFile
        if (canonTarget != canonRoot && !canonTarget.path.startsWith(canonRoot.path + File.separator)) {
            throw SecurityException("Access denied outside workspace: $path")
        }
        return canonTarget
    }

    suspend fun readDumpDetail(dumpPath: String): CardDumpDetail? = withContext(Dispatchers.IO) {
        val file = runCatching { resolveWorkspaceFile(dumpPath) }.getOrNull() ?: return@withContext null
        if (!file.isFile) return@withContext null
        val text = runCatching { file.readText() }.getOrNull() ?: return@withContext null
        DumpParser.parseJsonDump(text, file.name).data
    }

    suspend fun exportEngagementZip(engagementFilter: String = ""): File = withContext(Dispatchers.IO) {
        mutex.withLock {
            val matchingCards = if (engagementFilter.isBlank()) {
                _cards.value
            } else {
                _cards.value.filter { it.engagement.equals(engagementFilter, ignoreCase = true) }
            }
            val safeName = engagementFilter.ifBlank { "proxmark-field-export" }
                .replace(Regex("[^A-Za-z0-9_.-]"), "_")
            val zipFile = File(exportDir, "$safeName.zip")

            ZipOutputStream(FileOutputStream(zipFile).buffered()).use { zos ->
                // Write cards summary JSON
                zos.putNextEntry(ZipEntry("cards-export.json"))
                val payload = json.encodeToString(CardsIndexPayload.serializer(), CardsIndexPayload(cards = matchingCards))
                zos.write(payload.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                val addedPaths = mutableSetOf("cards-export.json")
                val filesToInclude = if (engagementFilter.isBlank()) {
                    pm3Dir.walkTopDown().filter { it.isFile && !it.name.startsWith(".pm3-resources") }.toList()
                } else {
                    matchingCards.mapNotNull { c ->
                        c.summary.dumpFile?.let { runCatching { resolveWorkspaceFile(it) }.getOrNull() }
                    }.filter { it.isFile }
                }

                for (file in filesToInclude) {
                    val rel = normalizeRel(file.relativeTo(pm3Dir).path)
                    if (!addedPaths.add(rel)) continue
                    zos.putNextEntry(ZipEntry(rel))
                    file.inputStream().buffered().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            zipFile
        }
    }

    suspend fun wipeAllData() = withContext(Dispatchers.IO) {
        mutex.withLock {
            _cards.value = emptyList()
            pm3Dir.listFiles()?.forEach { child ->
                if (child.name !in setOf("cmdscripts", "dictionaries", "lualibs", "luascripts", "pyscripts", "resources", ".pm3-resources.json")) {
                    child.deleteRecursively()
                }
            }
            persistUnlocked(emptyList())
        }
    }

    // --------------------------------------------------------- Workspace File Browser

    suspend fun listWorkspaceDir(relativeDir: String = ""): List<WorkspaceEntry> = withContext(Dispatchers.IO) {
        val targetDir = if (relativeDir.isBlank()) pm3Dir else resolveWorkspaceFile(relativeDir)
        if (!targetDir.isDirectory) return@withContext emptyList()
        targetDir.listFiles()
            ?.filter { it.name !in HIDDEN_NAMES && !it.name.startsWith(".pm3-") }
            ?.map { f ->
                WorkspaceEntry(
                    name = f.name,
                    relativePath = normalizeRel(f.relativeTo(pm3Dir).path),
                    isDirectory = f.isDirectory,
                    sizeBytes = if (f.isFile) f.length() else 0L,
                    modifiedMs = f.lastModified(),
                )
            }
            ?.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            ?: emptyList()
    }

    suspend fun readWorkspaceText(relativePath: String, maxBytes: Int = 256 * 1024): String = withContext(Dispatchers.IO) {
        val file = resolveWorkspaceFile(relativePath)
        if (!file.isFile) throw IllegalArgumentException("Not a file: $relativePath")
        file.inputStream().use { input ->
            val buf = ByteArray(maxBytes)
            val read = input.read(buf)
            if (read <= 0) "" else String(buf, 0, read, Charsets.UTF_8)
        }
    }

    suspend fun createFolder(parentRel: String, name: String) = withContext(Dispatchers.IO) {
        val clean = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (clean.isEmpty() || clean == "." || clean == "..") throw IllegalArgumentException("Invalid folder name")
        val target = resolveWorkspaceFile(if (parentRel.isBlank()) clean else "$parentRel/$clean")
        target.mkdirs()
    }

    suspend fun deleteRelativePath(relativePath: String) = withContext(Dispatchers.IO) {
        val target = resolveWorkspaceFile(relativePath)
        if (target == pm3Dir.canonicalFile) throw SecurityException("Cannot delete workspace root")
        target.deleteRecursively()
        reloadInternal()
    }

    suspend fun importDocumentUris(targetRelDir: String, uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val destDir = if (targetRelDir.isBlank()) pm3Dir else resolveWorkspaceFile(targetRelDir)
        destDir.mkdirs()
        var imported = 0
        for (uri in uris) {
            val fileName = resolveDisplayName(uri) ?: "imported-${System.currentTimeMillis()}.bin"
            val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val dest = resolveWorkspaceFile(if (targetRelDir.isBlank()) safeName else "$targetRelDir/$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
                imported++
            }
        }
        if (imported > 0) reloadInternal()
        imported
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) return cursor.getString(idx)
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun summaryFromDumpDetail(detail: CardDumpDetail, relPath: String): CardSummary {
        val ft = detail.fileType.lowercase()
        val (band, proto, label) = when {
            ft.startsWith("mfc") || ft == "mfcard" || !detail.sectors.isNullOrEmpty() ->
                Triple(Band.HF, CardProtocol.MFC, "MIFARE Classic")
            ft.contains("mfu") || ft.contains("ultralight") || ft.contains("ntag") ->
                Triple(Band.HF, CardProtocol.MFU, "MIFARE Ultralight / NTAG")
            ft.contains("iclass") -> Triple(Band.HF, CardProtocol.ICLASS, "iCLASS")
            ft.contains("calypso") || ft == "14b" -> Triple(Band.HF, CardProtocol.CALYPSO, "Calypso")
            ft == "15" -> Triple(Band.HF, CardProtocol.ISO15693, "ISO 15693")
            ft.contains("t55") -> Triple(Band.LF, CardProtocol.T5577, "T5577")
            else -> Triple(Band.HF, CardProtocol.ISO14443A, detail.chipType ?: "Card Dump")
        }
        return CardSummary(
            band = band,
            protocol = proto,
            protocolLabel = label,
            uid = detail.uid,
            atqa = detail.atqa,
            sak = detail.sak,
            chipType = detail.chipType,
            dumpFile = relPath,
        )
    }
}
