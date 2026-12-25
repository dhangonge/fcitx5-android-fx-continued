/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Same-directory rename is atomic on Android. Batches roll back on exceptions,
 * but do not provide isolation from external readers or process-crash recovery. */
object AtomicFileCommit {
    fun write(target: File, allowEmpty: Boolean = false, writer: (OutputStream) -> Unit) =
        batch { stage(target, allowEmpty, writer) }

    fun writeText(target: File, text: String) = write(target) { it.write(text.toByteArray()) }

    fun <T> batch(block: Batch.() -> T): T = transact(File::renameTo, block)

    @Synchronized
    internal fun <T> transact(move: (File, File) -> Boolean, block: Batch.() -> T): T {
        val batch = Batch(move)
        return try {
            val result = batch.block()
            batch.commit()
            result
        } finally {
            batch.cleanUp()
        }
    }

    class Batch internal constructor(private val move: (File, File) -> Boolean) {
        private class Entry(val target: File, val staged: File) {
            var backup: File? = null
            var changed = false
        }

        private val entries = linkedMapOf<File, Entry>()
        private val directories = mutableListOf<File>()
        private val temporary = mutableSetOf<File>()
        private var committed = false

        fun directory(dir: File) {
            if (dir.isDirectory) return
            dir.parentFile?.let(::directory)
            if (dir.mkdir()) directories += dir
            else if (!dir.isDirectory) throw IOException("Cannot create directory $dir")
        }

        private fun temp(target: File) = File.createTempFile(".import-", ".tmp", target.parentFile)
            .also { temporary += it }

        fun stage(file: File, allowEmpty: Boolean = false, writer: (OutputStream) -> Unit) {
            val target = file.canonicalFile
            require(target !in entries) { "Duplicate import target $target" }
            require(!target.exists() || target.isFile) { "Not a file: $target" }
            directory(requireNotNull(target.parentFile))
            val staged = temp(target)
            staged.outputStream().use {
                writer(it)
                it.flush()
            }
            if (staged.length() == 0L && (!allowEmpty || target.length() > 0L)) {
                throw IOException("Empty import for $target")
            }
            entries[target] = Entry(target, staged)
        }

        internal fun commit() {
            // Keep every original in place until all backup copies have succeeded.
            if (entries.size > 1) entries.values.forEach { entry ->
                val target = entry.target
                if (target.exists()) {
                    val backup = temp(target)
                    target.inputStream().use { input -> backup.outputStream().use { input.copyTo(it) } }
                    if (backup.length() != target.length()) throw IOException("Incomplete backup of $target")
                    entry.backup = backup
                }
            }
            try {
                entries.values.forEach { entry ->
                    val target = entry.target
                    if (!move(entry.staged, target)) {
                        // Some filesystems only support renaming to an unused name.
                        if (!target.isFile) throw IOException("Cannot install $target")
                        val original = temp(target)
                        if (!original.delete() || !move(target, original)) throw IOException("Cannot move $target")
                        entry.backup = original
                        entry.changed = true
                        if (!move(entry.staged, target)) throw IOException("Cannot install $target")
                    }
                    entry.changed = true
                }
                committed = true
            } catch (failure: Throwable) {
                entries.values.toList().asReversed().filter { it.changed }.forEach { entry ->
                    val backup = entry.backup
                    val target = entry.target
                    try {
                        if (backup == null) {
                            if (!target.delete()) throw IOException("Cannot undo creation of $target")
                        } else if (!move(backup, target)) {
                            if ((target.exists() && !target.delete()) || !move(backup, target)) {
                                throw IOException("Cannot restore $target from $backup")
                            }
                        }
                    } catch (restoreFailure: Throwable) {
                        // Never discard the last good copy if the filesystem itself fails.
                        if (backup != null) temporary.remove(backup)
                        failure.addSuppressed(restoreFailure)
                    }
                }
                throw failure
            }
        }

        internal fun cleanUp() {
            temporary.forEach { it.delete() }
            if (!committed) directories.asReversed().forEach { it.delete() }
        }
    }
}
