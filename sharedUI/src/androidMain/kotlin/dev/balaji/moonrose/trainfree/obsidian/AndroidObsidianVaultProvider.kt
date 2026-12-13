package dev.balaji.moonrose.trainfree.obsidian

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PREFS_NAME = "obsidian_vault_prefs"
private const val KEY_TREE_URI = "tree_uri"
private const val KEY_FOLDER_NAME = "folder_name"
private const val MARKDOWN_MIME_TYPE = "text/markdown"

/**
 * Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) implementation
 * of [ObsidianVaultProvider] using built-in [DocumentsContract] APIs.
 */
class AndroidObsidianVaultProvider(context: Context) : ObsidianVaultProvider {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override suspend fun isFolderConfigured(): Boolean = withContext(Dispatchers.IO) {
        persistedTreeUri() != null
    }

    override suspend fun configuredFolderName(): String? = withContext(Dispatchers.IO) {
        if (persistedTreeUri() == null) return@withContext null
        prefs.getString(KEY_FOLDER_NAME, null)?.takeIf { it.isNotBlank() }
    }

    override suspend fun clearFolder() {
        withContext(Dispatchers.IO) {
            val existing = prefs.getString(KEY_TREE_URI, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }
            if (existing != null) {
                runCatching {
                    appContext.contentResolver.releasePersistableUriPermission(
                        existing,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
            prefs.edit()
                .remove(KEY_TREE_URI)
                .remove(KEY_FOLDER_NAME)
                .apply()
        }
    }

    override suspend fun writeMarkdownFile(
        subfolderSegments: List<String>,
        fileName: String,
        content: String,
    ): ObsidianWriteResult = withContext(Dispatchers.IO) {
        val treeUri = persistedTreeUri()
            ?: return@withContext ObsidianWriteFailure(ObsidianErrorKind.PERMISSION_DENIED)

        try {
            val resolver = appContext.contentResolver
            var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)

            for (segment in subfolderSegments) {
                val existingDirId = findChildDocumentId(
                    treeUri = treeUri,
                    parentDocId = currentDocId,
                    displayName = segment,
                    wantDirectory = true,
                )
                currentDocId = if (existingDirId != null) {
                    existingDirId
                } else {
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                    val createdDirUri = DocumentsContract.createDocument(
                        resolver,
                        parentUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        segment,
                    ) ?: return@withContext ObsidianWriteFailure(ObsidianErrorKind.IO_ERROR)
                    DocumentsContract.getDocumentId(createdDirUri)
                }
            }

            val existingFileId = findChildDocumentId(
                treeUri = treeUri,
                parentDocId = currentDocId,
                displayName = fileName,
                wantDirectory = false,
            )
            val fileUri = if (existingFileId != null) {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, existingFileId)
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                DocumentsContract.createDocument(
                    resolver,
                    parentUri,
                    MARKDOWN_MIME_TYPE,
                    fileName,
                ) ?: return@withContext ObsidianWriteFailure(ObsidianErrorKind.IO_ERROR)
            }

            // Use "wt" so Android 10+ truncates existing files when overwritten with shorter text.
            val stream = resolver.openOutputStream(fileUri, "wt")
                ?: return@withContext ObsidianWriteFailure(ObsidianErrorKind.IO_ERROR)
            stream.use { output ->
                output.write(content.toByteArray(Charsets.UTF_8))
                output.flush()
            }
            ObsidianWriteSuccess(syncedAtMillis = System.currentTimeMillis())
        } catch (_: SecurityException) {
            ObsidianWriteFailure(ObsidianErrorKind.PERMISSION_DENIED)
        } catch (_: Throwable) {
            ObsidianWriteFailure(ObsidianErrorKind.IO_ERROR)
        }
    }

    private fun persistedTreeUri(): Uri? {
        val raw = prefs.getString(KEY_TREE_URI, null) ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val hasPermission = appContext.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == uri && perm.isReadPermission && perm.isWritePermission
        }
        return uri.takeIf { hasPermission }
    }

    private fun findChildDocumentId(
        treeUri: Uri,
        parentDocId: String,
        displayName: String,
        wantDirectory: Boolean,
    ): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx) ?: continue
                val mime = cursor.getString(mimeIdx) ?: ""
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                if (isDir == wantDirectory && name.equals(displayName, ignoreCase = true)) {
                    return cursor.getString(idIdx)
                }
            }
        }
        return null
    }

    companion object {
        internal fun persistPickedTreeUri(context: Context, uri: Uri): Boolean {
            val appContext = context.applicationContext
            val resolver = appContext.contentResolver
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val granted = runCatching {
                resolver.takePersistableUriPermission(uri, flags)
            }.isSuccess
            if (!granted) return false

            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val previous = prefs.getString(KEY_TREE_URI, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }
            if (previous != null && previous != uri) {
                runCatching { resolver.releasePersistableUriPermission(previous, flags) }
            }

            val folderName = resolveTreeDisplayName(appContext, uri)
            prefs.edit()
                .putString(KEY_TREE_URI, uri.toString())
                .putString(KEY_FOLDER_NAME, folderName)
                .apply()
            return true
        }

        private fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
            runCatching {
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
                context.contentResolver.query(
                    rootUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)?.trim()
                        if (!name.isNullOrEmpty()) return name
                    }
                }
            }
            return treeUri.lastPathSegment
                ?.substringAfterLast(':')
                ?.substringAfterLast('/')
                ?.takeIf { it.isNotBlank() }
                ?: "Obsidian"
        }
    }
}
