/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import java.io.File
import java.io.InputStream

internal class KeySoundStore(private val directory: File) {
    companion object {
        const val MAX_BYTES = 1024 * 1024
        const val MAX_DURATION_MS = 2000L
    }

    fun file(name: String): File? {
        if (name.isBlank() || name.startsWith('.') || '/' in name || '\\' in name) return null
        return File(directory, name).takeIf {
            it.isFile && it.canonicalFile.parentFile == directory.canonicalFile
        }
    }

    fun names(): List<String> = directory.list().orEmpty().filter { file(it) != null }.sorted()

    suspend fun import(
        displayName: String,
        source: InputStream,
        validate: suspend (File) -> Boolean
    ): String {
        check(directory.isDirectory || directory.mkdirs())
        val temporary = File.createTempFile(".import-", ".tmp", directory)
        try {
            temporary.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var size = 0
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    size += count
                    require(count > 0 && size <= MAX_BYTES)
                    output.write(buffer, 0, count)
                }
                require(size > 0)
            }
            require(validate(temporary))
            val name = displayName.substringAfterLast('/').substringAfterLast('\\')
                .filterNot { it.isISOControl() }.take(64).trim(' ', '.').ifBlank { "sound" }
            return publish(temporary, name)
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    private fun publish(temporary: File, name: String): String {
        val base = name.substringBeforeLast('.')
        val suffix = name.removePrefix(base)
        var target = File(directory, name)
        var number = 2
        while (target.exists()) {
            target = File(directory, "$base ($number)$suffix")
            number++
        }
        check(temporary.renameTo(target))
        return target.name
    }
}
