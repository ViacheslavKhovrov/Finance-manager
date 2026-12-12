package com.moneymanager.core.persistence

import java.io.File
import java.util.UUID

data class PendingImportFile(
    val id: String,
    val fileName: String,
    val file: File,
    val createdAtMillis: Long,
)

/**
 * Stages files received via ACTION_SEND / SAF into a confined directory (`pending_imports/`)
 * with path-traversal guards.
 */
class SharedImportInbox(baseDir: File) {
    private val inboxDir: File = File(baseDir, "pending_imports")

    fun stageFile(originalFileName: String, bytes: ByteArray): PendingImportFile {
        if (!inboxDir.exists()) {
            inboxDir.mkdirs()
        }
        val safeBaseName = originalFileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._\\-а-яА-ЯёЁ]"), "_")
            .take(80)
            .ifBlank { "import.dat" }

        val id = UUID.randomUUID().toString()
        val target = resolveConfined("${id}_$safeBaseName")
        target.writeBytes(bytes)
        return PendingImportFile(
            id = id,
            fileName = safeBaseName,
            file = target,
            createdAtMillis = target.lastModified(),
        )
    }

    fun listPending(): List<PendingImportFile> {
        if (!inboxDir.exists()) return emptyList()
        return inboxDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                val rawName = f.name
                val idx = rawName.indexOf('_')
                val id = if (idx > 0) rawName.substring(0, idx) else rawName
                val displayName = if (idx > 0 && idx + 1 < rawName.length) rawName.substring(idx + 1) else rawName
                PendingImportFile(id, displayName, f, f.lastModified())
            }
            .orEmpty()
    }

    fun consume(file: File): Boolean {
        val canonicalInbox = inboxDir.canonicalFile
        val canonicalTarget = file.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalInbox.path + File.separator)) {
            return false
        }
        return canonicalTarget.delete()
    }

    fun clearAll() {
        inboxDir.listFiles()?.forEach { it.delete() }
    }

    private fun resolveConfined(fileName: String): File {
        val canonicalInbox = inboxDir.canonicalFile
        val candidate = File(canonicalInbox, fileName).canonicalFile
        require(candidate.path.startsWith(canonicalInbox.path + File.separator)) {
            "Path traversal rejected for file: $fileName"
        }
        return candidate
    }
}
