package com.example.aca.module

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import com.example.aca.data.SettingsRepository
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.model.SafFileItem
import com.example.aca.model.SafFolderEntry
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

/**
 * Storage Access Framework (SAF) file module. Operates strictly within user-selected document tree
 * URIs granted via ACTION_OPEN_DOCUMENT_TREE.
 */
class FilesModule(
  private val context: Context,
  private val settingsRepository: SettingsRepository,
) {
  suspend fun authorizeTreeUri(treeUri: Uri): SafFolderEntry {
    val takeFlags =
      Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching { context.contentResolver.takePersistableUriPermission(treeUri, takeFlags) }
    val displayName = resolveDocumentName(treeUri) ?: treeUri.lastPathSegment ?: "Authorized Folder"
    val entry =
      SafFolderEntry(
        uriString = treeUri.toString(),
        displayName = displayName,
        addedAtMs = System.currentTimeMillis(),
      )
    settingsRepository.addSafFolder(entry)
    return entry
  }

  suspend fun revokeFolder(uriString: String) {
    runCatching {
      val uri = Uri.parse(uriString)
      context.contentResolver.releasePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
      )
    }
    settingsRepository.removeSafFolder(uriString)
  }

  suspend fun listAuthorizedFolders(): ActionResult {
    val folders = settingsRepository.getCurrentSafFolders()
    val arr = JSONArray()
    folders.forEach { arr.put(it.toJson()) }
    return ActionResult(
      success = true,
      action = "files_list_folders",
      status = ActionStatus.VERIFIED,
      message = "Found ${folders.size} authorized SAF folder(s)",
      verified = true,
      data = JSONObject().put("folders", arr).put("count", folders.size),
    )
  }

  suspend fun listFiles(treeUriString: String, relativePath: String = ""): ActionResult {
    val treeUri =
      verifyAuthorizedTree(treeUriString)
        ?: return permissionUnavailable("files_list", "Folder URI is not authorized")
    val segments = sanitizeRelativePath(relativePath) ?: return invalidPath("files_list")
    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val targetDocId =
      resolveDocumentId(treeUri, rootDocId, segments)
        ?: return notFound("files_list", relativePath)

    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, targetDocId)
    val items = queryChildren(treeUri, childrenUri)
    val arr = JSONArray()
    items.forEach { arr.put(it.toJson()) }
    return ActionResult(
      success = true,
      action = "files_list",
      status = ActionStatus.VERIFIED,
      message = "Listed ${items.size} item(s)",
      verified = true,
      data =
        JSONObject().apply {
          put("tree_uri", treeUriString)
          put("path", segments.joinToString("/"))
          put("count", items.size)
          put("items", arr)
        },
    )
  }

  suspend fun readFile(
    treeUriString: String,
    relativePath: String,
    encoding: String = "utf8",
  ): ActionResult {
    val treeUri =
      verifyAuthorizedTree(treeUriString)
        ?: return permissionUnavailable("files_read", "Folder URI is not authorized")
    val segments = sanitizeRelativePath(relativePath) ?: return invalidPath("files_read")
    if (segments.isEmpty()) return invalidPath("files_read")

    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val targetDocId =
      resolveDocumentId(treeUri, rootDocId, segments)
        ?: return notFound("files_read", relativePath)
    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDocId)

    return runCatching {
        val bytes =
          context.contentResolver.openInputStream(docUri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
              val read = input.read(buf)
              if (read <= 0) break
              total += read
              if (total > MAX_READ_BYTES) {
                return@runCatching ActionResult(
                  success = false,
                  action = "files_read",
                  status = ActionStatus.FAILED,
                  message = "File exceeds max read limit ($MAX_READ_BYTES bytes)",
                  errorCode = "file_too_large",
                )
              }
              out.write(buf, 0, read)
            }
            out.toByteArray()
          }
            ?: return ActionResult(
              success = false,
              action = "files_read",
              status = ActionStatus.FAILED,
              message = "Unable to open input stream for '$relativePath'",
              errorCode = "read_failed",
            )

        val contentStr =
          if (encoding.equals("base64", ignoreCase = true)) {
            Base64.encodeToString(bytes, Base64.NO_WRAP)
          } else {
            String(bytes, StandardCharsets.UTF_8)
          }

        ActionResult(
          success = true,
          action = "files_read",
          status = ActionStatus.VERIFIED,
          message = "Read ${bytes.size} bytes from '$relativePath'",
          verified = true,
          data =
            JSONObject().apply {
              put("path", segments.joinToString("/"))
              put("encoding", encoding.lowercase())
              put("size_bytes", bytes.size)
              put("content", contentStr)
            },
        )
      }
      .getOrElse {
        ActionResult(
          success = false,
          action = "files_read",
          status = ActionStatus.FAILED,
          message = "Read error: ${it.message}",
          errorCode = "read_error",
        )
      }
  }

  suspend fun writeFile(
    treeUriString: String,
    relativePath: String,
    content: String,
    mimeType: String = "text/plain",
    encoding: String = "utf8",
  ): ActionResult {
    val treeUri =
      verifyAuthorizedTree(treeUriString)
        ?: return permissionUnavailable("files_write", "Folder URI is not authorized")
    val segments = sanitizeRelativePath(relativePath) ?: return invalidPath("files_write")
    if (segments.isEmpty()) return invalidPath("files_write")

    val payloadBytes =
      if (encoding.equals("base64", ignoreCase = true)) {
        runCatching { Base64.decode(content, Base64.DEFAULT) }
          .getOrElse {
            return ActionResult(
              success = false,
              action = "files_write",
              status = ActionStatus.FAILED,
              message = "Invalid base64 payload",
              errorCode = "invalid_base64",
            )
          }
      } else {
        content.toByteArray(StandardCharsets.UTF_8)
      }

    if (payloadBytes.size > MAX_WRITE_BYTES) {
      return ActionResult(
        success = false,
        action = "files_write",
        status = ActionStatus.FAILED,
        message = "Write payload exceeds max size ($MAX_WRITE_BYTES bytes)",
        errorCode = "payload_too_large",
      )
    }

    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val parentSegments = segments.dropLast(1)
    val fileName = segments.last()
    val parentDocId =
      resolveDocumentId(treeUri, rootDocId, parentSegments)
        ?: return notFound("files_write", parentSegments.joinToString("/"))

    return runCatching {
        val existingDocId = findChildDocumentId(treeUri, parentDocId, fileName)
        val targetDocUri =
          if (existingDocId != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existingDocId)
          } else {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            DocumentsContract.createDocument(context.contentResolver, parentUri, mimeType, fileName)
              ?: return@runCatching ActionResult(
                success = false,
                action = "files_write",
                status = ActionStatus.FAILED,
                message = "Could not create document '$fileName'",
                errorCode = "create_failed",
              )
          }

        context.contentResolver.openOutputStream(targetDocUri, "wt")?.use { out ->
          out.write(payloadBytes)
          out.flush()
        }
          ?: return@runCatching ActionResult(
            success = false,
            action = "files_write",
            status = ActionStatus.FAILED,
            message = "Could not open output stream for '$fileName'",
            errorCode = "write_failed",
          )

        ActionResult(
          success = true,
          action = "files_write",
          status = ActionStatus.VERIFIED,
          message = "Wrote ${payloadBytes.size} bytes to '${segments.joinToString("/")}'",
          verified = true,
          data =
            JSONObject().apply {
              put("path", segments.joinToString("/"))
              put("uri", targetDocUri.toString())
              put("size_bytes", payloadBytes.size)
            },
        )
      }
      .getOrElse {
        ActionResult(
          success = false,
          action = "files_write",
          status = ActionStatus.FAILED,
          message = "Write error: ${it.message}",
          errorCode = "write_error",
        )
      }
  }

  suspend fun createFolder(treeUriString: String, relativePath: String): ActionResult {
    val treeUri =
      verifyAuthorizedTree(treeUriString)
        ?: return permissionUnavailable("files_mkdir", "Folder URI is not authorized")
    val segments = sanitizeRelativePath(relativePath) ?: return invalidPath("files_mkdir")
    if (segments.isEmpty()) return invalidPath("files_mkdir")

    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    var currentDocId = rootDocId
    for (segment in segments) {
      val existing = findChildDocumentId(treeUri, currentDocId, segment)
      if (existing != null) {
        currentDocId = existing
      } else {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
        val createdUri =
          DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            segment,
          )
            ?: return ActionResult(
              success = false,
              action = "files_mkdir",
              status = ActionStatus.FAILED,
              message = "Failed to create folder '$segment'",
              errorCode = "mkdir_failed",
            )
        currentDocId = DocumentsContract.getDocumentId(createdUri)
      }
    }

    return ActionResult(
      success = true,
      action = "files_mkdir",
      status = ActionStatus.VERIFIED,
      message = "Folder '${segments.joinToString("/")}' ready",
      verified = true,
      data = JSONObject().put("path", segments.joinToString("/")),
    )
  }

  suspend fun deleteFile(treeUriString: String, relativePath: String): ActionResult {
    val treeUri =
      verifyAuthorizedTree(treeUriString)
        ?: return permissionUnavailable("file_delete", "Folder URI is not authorized")
    val segments = sanitizeRelativePath(relativePath) ?: return invalidPath("file_delete")
    if (segments.isEmpty()) return invalidPath("file_delete")

    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val targetDocId =
      resolveDocumentId(treeUri, rootDocId, segments)
        ?: return notFound("file_delete", relativePath)
    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDocId)

    val deleted = runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }.getOrDefault(false)
    return if (deleted) {
      ActionResult(
        success = true,
        action = "file_delete",
        status = ActionStatus.VERIFIED,
        message = "Deleted '${segments.joinToString("/")}'",
        verified = true,
        data = JSONObject().put("path", segments.joinToString("/")),
      )
    } else {
      ActionResult(
        success = false,
        action = "file_delete",
        status = ActionStatus.FAILED,
        message = "Android could not delete '${segments.joinToString("/")}'",
        errorCode = "delete_failed",
      )
    }
  }

  private suspend fun verifyAuthorizedTree(treeUriString: String): Uri? {
    val allowed = settingsRepository.getCurrentSafFolders().any { it.uriString == treeUriString }
    if (!allowed) return null
    return runCatching { Uri.parse(treeUriString) }.getOrNull()
  }

  private fun sanitizeRelativePath(raw: String): List<String>? {
    if (raw.isBlank()) return emptyList()
    val parts = raw.trim().trim('/').split('/').filter { it.isNotEmpty() }
    if (parts.any { it == "." || it == ".." || it.contains('\u0000') }) return null
    return parts
  }

  private fun resolveDocumentId(treeUri: Uri, rootDocId: String, segments: List<String>): String? {
    var currentId = rootDocId
    for (segment in segments) {
      currentId = findChildDocumentId(treeUri, currentId, segment) ?: return null
    }
    return currentId
  }

  private fun findChildDocumentId(treeUri: Uri, parentDocId: String, name: String): String? {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      )
    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
      val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
      val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      while (cursor.moveToNext()) {
        val childName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
        if (childName == name && idIdx >= 0) {
          return cursor.getString(idIdx)
        }
      }
    }
    return null
  }

  private fun queryChildren(treeUri: Uri, childrenUri: Uri): List<SafFileItem> {
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
      )
    val results = mutableListOf<SafFileItem>()
    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
      val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
      val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
      val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
      val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

      while (cursor.moveToNext() && results.size < 250) {
        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else docId
        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else "application/octet-stream"
        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
        val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        results.add(
          SafFileItem(
            name = name,
            uriString = docUri.toString(),
            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
            sizeBytes = size,
            mimeType = mime,
            lastModifiedMs = mod,
          )
        )
      }
    }
    return results.sortedWith(compareByDescending<SafFileItem> { it.isDirectory }.thenBy { it.name.lowercase() })
  }

  private fun resolveDocumentName(treeUri: Uri): String? {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    return runCatching {
        context.contentResolver
          .query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
          ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      }
      .getOrNull()
  }

  private fun permissionUnavailable(action: String, msg: String) =
    ActionResult(
      success = false,
      action = action,
      status = ActionStatus.PERMISSION_UNAVAILABLE,
      message = msg,
      errorCode = "saf_folder_not_authorized",
    )

  private fun invalidPath(action: String) =
    ActionResult(
      success = false,
      action = action,
      status = ActionStatus.FAILED,
      message = "Invalid or unsafe relative path",
      errorCode = "invalid_path",
    )

  private fun notFound(action: String, path: String) =
    ActionResult(
      success = false,
      action = action,
      status = ActionStatus.FAILED,
      message = "Path '$path' not found inside authorized folder",
      errorCode = "file_not_found",
    )

  companion object {
    private const val MAX_READ_BYTES = 512 * 1024
    private const val MAX_WRITE_BYTES = 512 * 1024
  }
}
