/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.util.Locale

data class ClipboardSharedContent(
    val uri: Uri,
    val mimeType: String
)

object ClipboardUriStore {
    private const val FILE_PROVIDER_SUFFIX = ".fileprovider"
    private const val DEFAULT_MIME_TYPE = "application/octet-stream"
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val OPEN_RETRY_COUNT = 5
    private const val OPEN_RETRY_DELAY_MS = 120L

    fun String.toClipboardUriOrNull(): Uri? {
        return if (startsWith("content://") || startsWith("file://")) Uri.parse(this) else null
    }

    fun stageForCommit(context: Context, raw: String): ClipboardSharedContent? {
        val uri = raw.toClipboardUriOrNull() ?: return null
        return stageForCommit(context, uri)
    }

    fun stageForCommit(context: Context, uri: Uri): ClipboardSharedContent? {
        val mimeType = resolveMimeType(context, uri)
        if (uri.authority == context.packageName + FILE_PROVIDER_SUFFIX) {
            return ClipboardSharedContent(uri, mimeType)
        }
        val displayName = resolveDisplayName(context, uri, mimeType)
        return try {
            val file = openInputStreamWithRetry(context, uri)?.use { input ->
                ClipboardMediaCache.copy(context.cacheDir, displayName, input)
            } ?: return null
            ClipboardSharedContent(cacheUri(context, file), mimeType)
        } catch (error: Exception) {
            Timber.w("Failed to stage clipboard item: %s", error.javaClass.simpleName)
            null
        }
    }

    internal fun saveIncoming(context: Context, fileName: String, bytes: ByteArray): Uri =
        cacheUri(context, ClipboardMediaCache.save(context.cacheDir, fileName, bytes))

    private fun cacheUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + FILE_PROVIDER_SUFFIX, file)

    internal fun retainedPrefix(packageName: String) =
        "content://" + packageName + FILE_PROVIDER_SUFFIX + "/clipboard_retained/"

    private fun cachePrefix(context: Context) =
        "content://" + context.packageName + FILE_PROVIDER_SUFFIX + "/" + ClipboardMediaCache.DIRECTORY + "/"

    // Retention changes only the FileProvider root. A legacy flat filename
    // cannot identify content, so it must never be used to merge history.
    internal fun retainedAlias(context: Context, raw: String): String? {
        val cache = cachePrefix(context)
        if (!raw.startsWith(cache)) return null
        val path = raw.substring(cache.length)
        if (!ClipboardMediaCache.hasContentKey(path)) return null
        return retainedPrefix(context.packageName) + path
    }

    /** Android may evict cache files even while their history rows are protected. */
    internal fun retain(context: Context, raw: String): String {
        if (raw.startsWith(retainedPrefix(context.packageName))) return raw
        val uri = requireNotNull(raw.toClipboardUriOrNull())
        val name = resolveDisplayName(context, uri, resolveMimeType(context, uri))
        val file = requireNotNull(openInputStreamWithRetry(context, uri)).use {
            ClipboardMediaCache.copy(context.filesDir, name, it)
        }
        return cacheUri(context, file).toString()
    }

    internal fun prune(context: Context, active: List<String>) {
        fun paths(prefix: String) = active.mapNotNullTo(mutableSetOf()) {
            if (it.startsWith(prefix)) Uri.decode(it.removePrefix(prefix)) else null
        }
        ClipboardMediaCache.prune(context.cacheDir, paths(cachePrefix(context)))
        ClipboardMediaCache.prune(context.filesDir, paths(retainedPrefix(context.packageName)), keepUnused = 0)
    }

    internal fun openInputStream(context: Context, uri: Uri) = when (uri.scheme?.lowercase(Locale.ROOT)) {
        ContentResolver.SCHEME_CONTENT -> runCatching {
            context.contentResolver.openInputStream(uri)
        }.getOrNull() ?: resolveExternalStorageFile(uri)?.takeIf(File::exists)?.let(::FileInputStream)

        ContentResolver.SCHEME_FILE -> uri.path?.let { FileInputStream(it) }
        else -> null
    }

    private fun openInputStreamWithRetry(context: Context, uri: Uri) =
        (0 until OPEN_RETRY_COUNT).firstNotNullOfOrNull { attempt ->
            val stream = runCatching { openInputStream(context, uri) }.getOrNull()
            if (stream == null && attempt < OPEN_RETRY_COUNT - 1) {
                Thread.sleep(OPEN_RETRY_DELAY_MS)
            }
            stream
        }

    private fun resolveDisplayName(context: Context, uri: Uri, mimeType: String): String {
        val sourceName = when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_CONTENT -> runCatching {
                context.contentResolver.queryFileName(uri)
            }.getOrNull() ?: resolveExternalStorageFile(uri)?.name

            ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).name }
            else -> null
        }
        val baseName = sourceName
            ?.substringAfterLast('/')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "clipboard"
        if (baseName.substringAfterLast('.', "").isNotBlank()) return baseName
        val extension = MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(mimeType)
            ?.takeIf { it.isNotBlank() }
        return if (extension != null) "$baseName.$extension" else baseName
    }

    private fun resolveMimeType(context: Context, uri: Uri): String {
        return runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: uri.path
                ?.substringAfterLast('.', "")
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotBlank() }
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
            ?: resolveExternalStorageFile(uri)
                ?.extension
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotBlank() }
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
            ?: DEFAULT_MIME_TYPE
    }

    private fun resolveExternalStorageFile(uri: Uri): File? {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val documentPath = runCatching {
            DocumentsContract.getDocumentId(uri)
        }.getOrElse {
            runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        } ?: return null
        val parts = documentPath.split(":", limit = 2)
        if (parts.size != 2) return null
        val (volume, relativePath) = parts[0] to parts[1]
        val absolutePath = when {
            volume.equals("primary", ignoreCase = true) -> {
                if (relativePath.isBlank()) "/storage/emulated/0" else "/storage/emulated/0/$relativePath"
            }

            volume.isNotBlank() -> {
                if (relativePath.isBlank()) "/storage/$volume" else "/storage/$volume/$relativePath"
            }

            else -> return null
        }
        return File(absolutePath)
    }
}
