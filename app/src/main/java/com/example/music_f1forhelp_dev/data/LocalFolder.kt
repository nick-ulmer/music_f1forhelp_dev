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
        get() = try {
            Uri.decode(treeUri.lastPathSegment ?: treeUri.toString()).substringAfter(':')
        } catch (_: Exception) {
            treeUri.toString()
        }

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
                            directoryCache[relPath] = documentId
                            pending.add(documentId to relPath)
                        } else {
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

    fun copyOut(file: LocalFile, destination: File): Boolean {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, file.documentId)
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

    fun writeFile(relPath: String, source: File) {
        val cleaned = relPath.trim('/').replace('\\', '/')
        val slash = cleaned.lastIndexOf('/')
        val directoryPath = if (slash < 0) "" else cleaned.substring(0, slash)
        val fileName = if (slash < 0) cleaned else cleaned.substring(slash + 1)
        if (fileName.isBlank()) throw IOException("Bad destination path: $relPath")

        val parentId = ensureDirectory(directoryPath)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)

        deleteChildIfPresent(parentId, fileName)

        val mimeType = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

        val newUri = DocumentsContract.createDocument(resolver, parentUri, mimeType, fileName)
            ?: throw IOException("Could not create $fileName in the chosen folder.")

        correctNameIfChanged(newUri, fileName)

        resolver.openOutputStream(newUri, "wt").use { output ->
            if (output == null) throw IOException("Could not write $fileName.")
            source.inputStream().use { it.copyTo(output, 64 * 1024) }
        }
    }

    fun delete(file: LocalFile): Boolean =
        try {
            DocumentsContract.deleteDocument(
                resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, file.documentId)
            )
        } catch (_: Exception) {
            false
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
            // Best-effort delete before create.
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

    companion object {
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
