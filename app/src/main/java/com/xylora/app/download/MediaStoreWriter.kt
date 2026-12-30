package com.xylora.app.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileInputStream

object MediaStoreWriter {

    private const val HIDDEN_FOLDER = ".Vitreo"
    private const val NO_MEDIA = ".nomedia"
    private const val OFFLINE_DIR = "offline"
    private const val TREE_AUTHORITY = "com.android.externalstorage.documents"

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        return cleaned.ifBlank { "video" }.take(120)
    }

    fun privateFile(context: Context, id: String): File =
        File(File(context.filesDir, OFFLINE_DIR).apply { mkdirs() }, "$id.mp4")

    fun exportCompleted(
        context: Context,
        id: String,
        treeLocation: String?,
        source: File,
        displayName: String,
        playlistName: String = ""
    ): String {
        if (!treeLocation.isNullOrBlank()) {
            val tree = Uri.parse(treeLocation)
            if (tree.scheme == "content" && tree.authority == TREE_AUTHORITY) {
                return saveToTree(context, tree, source, displayName, playlistName)
            }
        }
        val target = privateFile(context, id)
        if (!source.renameTo(target)) source.copyTo(target, overwrite = true)
        return Uri.fromFile(target).toString()
    }

    fun isReadable(context: Context, location: String): Boolean =
        location.isNotBlank() && runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(location), "r")?.use { true } ?: false
        }.getOrDefault(false)

    fun delete(context: Context, location: String) {
        if (location.isBlank()) return
        val uri = Uri.parse(location)
        runCatching {
            when {
                uri.scheme == "file" -> uri.path?.let { File(it).delete() }
                DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(context.contentResolver, uri)
                else -> context.contentResolver.delete(uri, null, null)
            }
        }
    }

    fun hideExisting(context: Context, id: String, location: String): String? {
        val uri = Uri.parse(location)
        if (uri.scheme != "content" || !isReadable(context, location)) return null
        if (DocumentsContract.isDocumentUri(context, uri)) {
            val documentId = DocumentsContract.getDocumentId(uri)
            if (documentId.contains("/$HIDDEN_FOLDER/") || documentId.contains(":$HIDDEN_FOLDER/")) return null
        }
        val target = privateFile(context, id)
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { input.copyTo(it, 128 * 1024) }
            } != null
        }.getOrDefault(false)
        if (!copied) {
            target.delete()
            return null
        }
        return Uri.fromFile(target).toString()
    }

    /** Locked so that downloads finishing together don't create the same folder twice. */
    @Synchronized
    private fun playlistFolder(context: Context, treeUri: Uri, playlistName: String): Uri {
        val hidden = hiddenFolder(context, treeUri)
        if (playlistName.isBlank()) return hidden
        val name = sanitizeFileName(playlistName)
        return findChild(context, treeUri, hidden, name)
            ?: DocumentsContract.createDocument(context.contentResolver, hidden, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: error("Cannot create playlist folder")
    }

    private fun saveToTree(context: Context, treeUri: Uri, source: File, displayName: String, playlistName: String): String {
        val resolver = context.contentResolver
        val folder = playlistFolder(context, treeUri, playlistName)
        val name = if (displayName.endsWith(".mp4", ignoreCase = true)) displayName else "$displayName.mp4"
        val document = DocumentsContract.createDocument(resolver, folder, "video/mp4", name)
            ?: error("Cannot create document in selected folder")
        try {
            resolver.openOutputStream(document)?.use { out ->
                FileInputStream(source).use { input -> input.copyTo(out, 128 * 1024) }
            } ?: error("Cannot open document stream")
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw t
        }
        return document.toString()
    }

    private fun hiddenFolder(context: Context, treeUri: Uri): Uri {
        val resolver = context.contentResolver
        val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val folder = findChild(context, treeUri, root, HIDDEN_FOLDER)
            ?: DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, HIDDEN_FOLDER)
            ?: error("Cannot create hidden folder")
        if (findChild(context, treeUri, folder, NO_MEDIA) == null) {
            DocumentsContract.createDocument(resolver, folder, "application/octet-stream", NO_MEDIA)
                ?: error("Cannot hide the download folder")
        }
        return folder
    }

    private fun findChild(context: Context, treeUri: Uri, parent: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(parent))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == name) {
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0))
                }
            }
        }
        return null
    }
}
