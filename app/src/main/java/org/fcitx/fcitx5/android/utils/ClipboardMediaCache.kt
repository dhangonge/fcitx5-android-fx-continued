/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

internal object ClipboardMediaCache {
    const val DIRECTORY = "clipboard_shared"
    private const val KEEP_UNUSED = 32
    private val contentDirectory = Regex("[0-9a-f]{64}")
    fun hasContentKey(path: String): Boolean =
        path.indexOf('/') == 64 && path.length > 65 && path.lastIndexOf('/') == 64 &&
            path.substring(0, 64).matches(contentDirectory)

    private val unsafeName = Regex("[^\\p{L}\\p{N} ._()-]")

    private fun cacheName(displayName: String): String {
        val name = displayName.substringAfterLast('/').substringAfterLast('\\')
            .replace(unsafeName, "_").trim(' ', '.').ifEmpty { "clipboard.bin" }
        if (name.toByteArray().size <= 255) return name
        val extension = name.substringAfterLast('.', "")
            .takeIf { it.isNotEmpty() && it.length <= 16 } ?: "bin"
        return "clipboard.$extension"
    }

    fun copy(cacheDir: File, displayName: String, input: InputStream): File {
        val part = File.createTempFile("clipboard-", ".part", cacheDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(part.outputStream(), digest).use { input.copyTo(it) }
            return install(cacheDir, displayName, digest.digest(), part.length()) { target ->
                if (!part.renameTo(target)) throw IOException("Unable to cache clipboard item")
            }
        } finally {
            part.delete()
        }
    }

    fun save(cacheDir: File, displayName: String, bytes: ByteArray): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
        return install(cacheDir, displayName, hash, bytes.size.toLong()) { target ->
            AtomicFileCommit.write(target, allowEmpty = true) { it.write(bytes) }
        }
    }

    // The URI is also the history and thumbnail key. Keep the display name but never
    // replace the content behind an older URI, even after Android has evicted a file.
    @Synchronized
    private fun install(
        cacheDir: File,
        displayName: String,
        digest: ByteArray,
        length: Long,
        write: (File) -> Unit
    ): File {
        val root = File(cacheDir, DIRECTORY)
        val name = cacheName(displayName)
        val key = digest.joinToString("") { "%02x".format(it) }
        val dir = File(root, key)
        val target = File(dir, name)
        if (target.isFile && target.length() == length) return target
        // Keep the original history row when upgrading from the flat cache.
        val legacy = File(root, name)
        if (legacy.isFile && legacy.length() == length && legacy.matches(digest)) return legacy
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create clipboard cache")
        try {
            write(target)
        } finally {
            if (!target.exists()) dir.delete()
        }
        return target
    }

    private fun File.matches(expected: ByteArray): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().contentEquals(expected)
    }

    @Synchronized
    fun prune(cacheDir: File, activePaths: Set<String>, keepUnused: Int = KEEP_UNUSED) {
        val root = File(cacheDir, DIRECTORY)
        val files = root.listFiles()?.flatMap { item ->
            when {
                item.isFile -> listOf(item)
                item.name.matches(contentDirectory) -> item.listFiles()?.filter { it.isFile }.orEmpty()
                else -> emptyList()
            }
        } ?: return
        files.filterNot { it.relativeTo(root).path in activePaths }
            .sortedByDescending { it.lastModified() }
            .drop(keepUnused)
            .forEach { file ->
                if (file.delete() && file.parentFile != root) file.parentFile?.delete()
            }
    }
}
