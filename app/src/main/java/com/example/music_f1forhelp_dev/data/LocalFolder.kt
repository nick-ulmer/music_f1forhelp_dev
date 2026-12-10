package com.example.music_f1forhelp_dev.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Storage Access Framework wrapper for the chosen music folder.
 */
class LocalFolder(private val context: Context, val treeUri: Uri) {

    private val resolver: ContentResolver get() = context.contentResolver
    private val rootDocumentId: String = DocumentsContract.getTreeDocumentId(treeUri)
    private val directoryCache = HashMap<String, String>()

    private val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
    )

    val displayPath: String
        get() = extractDisplayPath(treeUri)

    fun listAll(): Map<String, LocalFile> {
        val found = HashMap<String, LocalFile>()
        val pending = ArrayDeque<Pair<String, String>>()
        pending.add(rootDocumentId to "")

        while (pending.isNotEmpty()) {
            val (parentId, prefix) = pending.removeFirst()
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)

            try {
                resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val documentId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mimeType = cursor.getString(2)
                        val size = if (cursor.isNull(3)) 0L else cursor.getLong(3)

                        val relPath = if (prefix.isEmpty()) name else "$prefix/$name"

                        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                            // Keep `_sync` internal to sync metadata so it never appears as music.
                            if (relPath == SYNC_DIR) {
                                directoryCache[relPath] = documentId
                                continue
                            }
                            directoryCache[relPath] = documentId
                            pending.add(documentId to relPath)
                        } else {
                            if (prefix.isEmpty() && name in IGNORED_ROOT_FILES) continue
                            found[relPath] = LocalFile(relPath, size, documentId)
                        }
                    }
                }
            } catch (_: Exception) {
                // Skip unreadable folders instead of aborting the whole scan.
            }
        }
        return found
    }

    fun readCatalogDb(destination: File): Boolean {
        val dbDocId = findChild(rootDocumentId, CATALOG_DB_NAME, directoriesOnly = false) ?: return false
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dbDocId)
        return try {
            destination.parentFile?.mkdirs()
            resolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        }
    }

    fun writeCatalogDb(source: File) {
        writeFile(CATALOG_DB_NAME, source)
    }

    fun readSyncDb(destination: File): Boolean {
        val syncDirId = findChild(rootDocumentId, SYNC_DIR, directoriesOnly = true) ?: return false
        val dbDocId = findChild(syncDirId, SYNC_DB_NAME, directoriesOnly = false) ?: return false
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dbDocId)
        return try {
            destination.parentFile?.mkdirs()
            resolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        }
    }

    fun writeSyncDb(source: File) {
        writeFile("$SYNC_DIR/$SYNC_DB_NAME", source)
    }

    fun sha256(file: LocalFile): String? {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, file.documentId)
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            } ?: return null
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    fun writeFile(relPath: String, source: File) {
        writeStream(relPath) { output ->
            source.inputStream().use { it.copyTo(output, 64 * 1024) }
        }
    }

    fun writeBytes(relPath: String, bytes: ByteArray) {
        writeStream(relPath) { output ->
            output.write(bytes)
        }
    }

    private fun writeStream(relPath: String, writer: (java.io.OutputStream) -> Unit) {
        val cleaned = cleanRelPath(relPath)
        val slash = cleaned.lastIndexOf('/')
        val directoryPath = if (slash < 0) "" else cleaned.substring(0, slash)
        val fileName = if (slash < 0) cleaned else cleaned.substring(slash + 1)
        if (fileName.isBlank()) throw IOException("Bad destination path: $relPath")

        val parentId = ensureDirectory(directoryPath)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)

        deleteChildIfPresent(parentId, fileName)

        val mimeType = mimeTypeFor(fileName)
        val newUri = DocumentsContract.createDocument(resolver, parentUri, mimeType, fileName)
            ?: throw IOException("Could not create $fileName in the chosen folder.")

        correctNameIfChanged(newUri, fileName)

        resolver.openOutputStream(newUri, "wt").use { output ->
            if (output == null) throw IOException("Could not write $fileName.")
            writer(output)
        }
    }

    /**
     * Moves/renames an existing file inside the chosen SAF folder without
     * re-downloading it. Falls back to copy+delete if the SAF provider rejects
     * `moveDocument`.
     */
    fun moveFile(fromRelPath: String, toRelPath: String) {
        val srcCleaned = cleanRelPath(fromRelPath)
        val dstCleaned = cleanRelPath(toRelPath)
        if (srcCleaned == dstCleaned) return

        val srcDirPath = srcCleaned.substringBeforeLast('/', "")
        val srcName = srcCleaned.substringAfterLast('/')
        val dstDirPath = dstCleaned.substringBeforeLast('/', "")
        val dstName = dstCleaned.substringAfterLast('/')
        if (srcName.isBlank() || dstName.isBlank()) {
            throw IOException("Invalid move path: $fromRelPath -> $toRelPath")
        }

        val srcParentId = findExistingDirectory(srcDirPath)
            ?: throw IOException("Source folder missing for $fromRelPath")
        val srcDocId = findChild(srcParentId, srcName, directoriesOnly = false)
            ?: throw IOException("Source file missing: $fromRelPath")

        val srcParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, srcParentId)
        val srcUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, srcDocId)

        val dstParentId = ensureDirectory(dstDirPath)
        val dstParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dstParentId)

        deleteChildIfPresent(dstParentId, dstName)

        if (srcParentId == dstParentId) {
            val renamed = try {
                DocumentsContract.renameDocument(resolver, srcUri, dstName)
            } catch (_: Exception) {
                null
            }
            if (renamed != null) {
                correctNameIfChanged(renamed, dstName)
                return
            }
        } else {
            val moved = try {
                DocumentsContract.moveDocument(resolver, srcUri, srcParentUri, dstParentUri)
            } catch (_: Exception) {
                null
            }
            if (moved != null) {
                if (srcName != dstName) {
                    val renamed = try {
                        DocumentsContract.renameDocument(resolver, moved, dstName)
                    } catch (_: Exception) {
                        null
                    }
                    correctNameIfChanged(renamed ?: moved, dstName)
                } else {
                    correctNameIfChanged(moved, dstName)
                }
                return
            }
        }

        // Fallback: copy stream via SAF then delete old document.
        val newUri = DocumentsContract.createDocument(
            resolver, dstParentUri, mimeTypeFor(dstName), dstName
        ) ?: throw IOException("Could not create $dstName during move.")
        correctNameIfChanged(newUri, dstName)

        resolver.openInputStream(srcUri).use { input ->
            if (input == null) throw IOException("Could not read $fromRelPath during move.")
            resolver.openOutputStream(newUri, "wt").use { output ->
                if (output == null) throw IOException("Could not write $toRelPath during move.")
                input.copyTo(output, 64 * 1024)
            }
        }
        DocumentsContract.deleteDocument(resolver, srcUri)
    }

    fun delete(file: LocalFile): Boolean =
        try {
            DocumentsContract.deleteDocument(
                resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, file.documentId)
            )
        } catch (_: Exception) {
            false
        }

    fun deleteByRelPath(relPath: String): Boolean {
        val cleaned = cleanRelPath(relPath)
        val dirPath = cleaned.substringBeforeLast('/', "")
        val fileName = cleaned.substringAfterLast('/')
        val parentId = findExistingDirectory(dirPath) ?: return true
        val docId = findChild(parentId, fileName, directoriesOnly = false) ?: return true
        return try {
            DocumentsContract.deleteDocument(
                resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            )
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Removes empty subdirectories starting from the deepest candidate paths
     * upward. Never removes the root folder or `_sync`.
     */
    fun pruneEmptyDirectories(candidateRelDirs: Collection<String>) {
        val allDirs = HashSet<String>()
        for (raw in candidateRelDirs) {
            var current = raw.trim('/').replace('\\', '/')
            while (current.isNotEmpty()) {
                if (current != SYNC_DIR && !current.startsWith("$SYNC_DIR/")) {
                    allDirs.add(current)
                }
                current = current.substringBeforeLast('/', "")
            }
        }

        val deepestFirst = allDirs.sortedByDescending { it.count { ch -> ch == '/' } }
        for (dirPath in deepestFirst) {
            val dirId = findExistingDirectory(dirPath) ?: continue
            if (isDirectoryEmpty(dirId)) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dirId)
                val deleted = try {
                    DocumentsContract.deleteDocument(resolver, uri)
                } catch (_: Exception) {
                    false
                }
                if (deleted) {
                    directoryCache.remove(dirPath)
                }
            }
        }
    }

    private fun isDirectoryEmpty(dirId: String): Boolean {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
        resolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null,
            null,
            null,
        )?.use { cursor ->
            return !cursor.moveToFirst()
        }
        return false
    }

    private fun findExistingDirectory(relDirPath: String): String? {
        if (relDirPath.isEmpty()) return rootDocumentId
        directoryCache[relDirPath]?.let { return it }

        var parentId = rootDocumentId
        var walked = ""
        for (part in relDirPath.split('/')) {
            if (part.isBlank()) continue
            walked = if (walked.isEmpty()) part else "$walked/$part"
            val cached = directoryCache[walked]
            if (cached != null) {
                parentId = cached
                continue
            }
            val found = findChild(parentId, part, directoriesOnly = true) ?: return null
            directoryCache[walked] = found
            parentId = found
        }
        return parentId
    }

    private fun ensureDirectory(relDirPath: String): String {
        if (relDirPath.isEmpty()) return rootDocumentId
        directoryCache[relDirPath]?.let { return it }

        var parentId = rootDocumentId
        var walked = ""
        for (part in relDirPath.split('/')) {
            if (part.isBlank()) continue
            walked = if (walked.isEmpty()) part else "$walked/$part"

            val cached = directoryCache[walked]
            if (cached != null) {
                parentId = cached
                continue
            }

            val existing = findChild(parentId, part, directoriesOnly = true)
            parentId = existing ?: createDirectory(parentId, part)
            directoryCache[walked] = parentId
        }
        return parentId
    }

    private fun createDirectory(parentId: String, name: String): String {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val uri = DocumentsContract.createDocument(
            resolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, name
        ) ?: throw IOException("Could not create the folder $name.")
        return DocumentsContract.getDocumentId(uri)
    }

    private fun findChild(parentId: String, name: String, directoriesOnly: Boolean): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val childName = cursor.getString(1) ?: continue
                if (!childName.equals(name, ignoreCase = false)) continue
                val isDirectory =
                    cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                if (directoriesOnly == isDirectory) return cursor.getString(0)
            }
        }
        return null
    }

    private fun deleteChildIfPresent(parentId: String, name: String) {
        val existingId = findChild(parentId, name, directoriesOnly = false) ?: return
        try {
            DocumentsContract.deleteDocument(
                resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, existingId)
            )
        } catch (_: Exception) {
            // Best-effort delete before create/move.
        }
    }

    private fun correctNameIfChanged(documentUri: Uri, wanted: String) {
        try {
            resolver.query(
                documentUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val actual = cursor.getString(0)
                    if (actual != null && actual != wanted) {
                        DocumentsContract.renameDocument(resolver, documentUri, wanted)
                    }
                }
            }
        } catch (_: Exception) {
            // Cosmetic only.
        }
    }

    private fun cleanRelPath(relPath: String): String =
        relPath.trim('/').replace('\\', '/')

    private fun mimeTypeFor(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return if (ext == "m3u8") {
            "audio/x-mpegurl"
        } else {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"
        }
    }

    companion object {
        const val SYNC_DIR = "_sync"
        const val SYNC_DB_NAME = "library.db"
        const val CATALOG_DB_NAME = "library.db"
        private val IGNORED_ROOT_FILES = setOf(
            "library.db",
            "library.db-wal",
            "library.db-shm",
            "library.db-journal",
        )

        fun extractDisplayPath(treeUri: Uri): String =
            try {
                Uri.decode(treeUri.lastPathSegment ?: treeUri.toString()).substringAfter(':')
            } catch (_: Exception) {
                treeUri.toString()
            }

        fun fromSaved(context: Context, saved: String?): LocalFolder? {
            if (saved.isNullOrBlank()) return null
            val uri = try { Uri.parse(saved) } catch (_: Exception) { return null }
            val held = context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isWritePermission
            }
            if (!held) return null
            return try {
                LocalFolder(context, uri)
            } catch (_: Exception) {
                null
            }
        }
    }
}
