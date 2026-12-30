/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.phrases

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.utils.appContext
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A local library independent of clipboard retention and engine data profiles. */
internal class PhraseStore(val directory: File) {
    companion object {
        const val SECTION = "saved_phrases"
        private const val NAME = "phrases.json"
        val local by lazy { PhraseStore(appContext.noBackupFilesDir.resolve(SECTION)) }
    }

    private val file = directory.resolve(NAME)
    private val changes = MutableStateFlow(0L)
    val books = changes.map { read() }

    @Synchronized
    private fun load(): PhraseBook {
        if (!file.exists()) return PhraseBook.Empty
        return file.inputStream().use(PhraseBook::read)
    }

    suspend fun read() = withContext(Dispatchers.IO) { load() }

    suspend fun update(edit: (PhraseBook) -> PhraseBook): PhraseBook = withContext(Dispatchers.IO) {
        synchronized(this@PhraseStore) {
            val current = load()
            val next = edit(current)
            if (next != current) {
                val bytes = next.bytes()
                check(directory.isDirectory || directory.mkdirs())
                val pending = File.createTempFile("phrases", ".tmp", directory)
                try {
                    pending.outputStream().use {
                        it.write(bytes)
                        it.fd.sync()
                    }
                    check(pending.renameTo(file))
                    changes.value++
                } finally {
                    pending.delete()
                }
            }
            next
        }
    }

    @Synchronized
    fun backup(output: ZipOutputStream) {
        if (!file.exists()) return
        output.putNextEntry(ZipEntry("$SECTION/$NAME"))
        output.write(load().bytes())
        output.closeEntry()
    }

    /** Validate and merge in staging before UserDataRestoreTransaction changes any live files. */
    @Synchronized
    fun restore(root: File, commit: () -> Unit) {
        val section = root.resolve(SECTION)
        if (!section.exists()) return commit()
        val incoming = section.resolve(NAME)
        if (!incoming.isFile) throw FileNotFoundException(NAME)
        require(section.listFiles()?.size == 1)
        val merged = load().merge(incoming.inputStream().use(PhraseBook::read))
        incoming.writeBytes(merged.bytes())
        commit()
        changes.value++
    }
}
