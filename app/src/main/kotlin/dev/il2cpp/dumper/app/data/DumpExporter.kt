package dev.il2cpp.dumper.app.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.File

/**
 * Copies a finished dump folder into the SAF tree picked in Settings → Output.
 * Uses only the persistable grant from the folder picker — no storage permission.
 */
object DumpExporter {
    /** Returns true when every file made it to [treeUriString]. */
    fun copyTo(context: Context, treeUriString: String, dir: File): Boolean {
        val resolver = context.contentResolver
        val tree = Uri.parse(treeUriString)
        val treeDoc = DocumentsContract.getTreeDocumentId(tree)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(tree, treeDoc)
        val dirUri = findChild(resolver, tree, treeDoc, dir.name)
            ?: DocumentsContract.createDocument(resolver, parentDocUri, DocumentsContract.Document.MIME_TYPE_DIR, dir.name)
            ?: return false
        val dirDoc = DocumentsContract.getDocumentId(dirUri)
        for (f in dir.listFiles() ?: return false) {
            if (!f.isFile) continue
            val fileUri = findChild(resolver, tree, dirDoc, f.name)
                ?: DocumentsContract.createDocument(resolver, dirUri, mimeFor(f.name), f.name)
                ?: return false
            val out = resolver.openOutputStream(fileUri) ?: return false
            out.use { stream -> f.inputStream().use { it.copyTo(stream) } }
        }
        return true
    }

    private fun findChild(resolver: ContentResolver, tree: Uri, parentDoc: String, name: String): Uri? {
        resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDoc),
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return null
    }

    private fun mimeFor(name: String): String = when {
        name.endsWith(".json") -> "application/json"
        name.endsWith(".cs") || name.endsWith(".h") || name.endsWith(".txt") -> "text/plain"
        name.endsWith(".py") -> "text/x-python"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', ""))
            ?: "application/octet-stream"
    }
}
