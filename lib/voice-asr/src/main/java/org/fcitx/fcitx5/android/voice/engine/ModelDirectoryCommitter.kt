/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.voice.engine

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal object ModelDirectoryCommitter {
    private const val BACKUP = ".bak."
    private val locks = ConcurrentHashMap<File, Any>()
    private val prepared = mutableSetOf<File>()

    // Both writers enter here before creating their first staging area in this process.
    @Synchronized
    fun staging(root: File): File {
        if (prepared.add(root)) {
            root.listFiles().orEmpty().filter { it.name.startsWith(".incoming-") }
                .forEach { it.deleteRecursively() }
        }
        return File(root, ".incoming-${UUID.randomUUID()}").apply { check(mkdir()) }
    }

    private fun lock(target: File) = locks.getOrPut(target) { Any() }

    private fun backup(target: File) = File(target.parentFile, BACKUP + target.name)

    private fun usable(dir: File) = StreamingModel.fromDirectory(dir) != null ||
        BatchModel.fromDirectory(dir) != null

    fun recover(root: File) {
        root.listFiles().orEmpty().filter { it.name.startsWith(BACKUP) }.forEach {
            val id = it.name.removePrefix(BACKUP)
            if (id.isEmpty() || id.startsWith('.')) return@forEach
            val target = File(root, id)
            synchronized(lock(target)) { recoverTarget(target) }
        }
    }

    private fun recoverTarget(target: File): Boolean {
        val old = backup(target)
        if (!old.exists()) return true
        if (usable(target)) return old.deleteRecursively()
        return (!target.exists() || target.deleteRecursively()) && old.renameTo(target)
    }

    fun commit(root: File, id: String, source: File, validate: (File) -> Boolean = ::usable) {
        require(id.isNotBlank() && !id.startsWith('.') && File(id).name == id)
        val target = File(root, id)
        synchronized(lock(target)) {
            check(validate(source)) { "Incomplete staged model" }
            check(recoverTarget(target)) { "Could not recover previous model" }
            val old = backup(target)
            val replacing = target.exists()
            if (replacing) check(target.renameTo(old)) { "Could not back up model" }
            try {
                // Staging is on the same filesystem. Never expose a partial copy.
                check(source.renameTo(target)) { "Could not move model into place" }
                check(validate(target)) { "Installed model is incomplete" }
            } catch (failure: Throwable) {
                if (target.exists() && !target.renameTo(source)) target.deleteRecursively()
                if (replacing && !old.renameTo(target)) {
                    throw IllegalStateException("Recovery pending for $id", failure)
                }
                throw failure
            }
            if (replacing) old.deleteRecursively() // Retried on the next scan.
        }
    }

    fun delete(target: File, onDeleted: () -> Unit): Boolean = synchronized(lock(target)) {
        if (!recoverTarget(target) || !target.deleteRecursively()) return@synchronized false
        onDeleted()
        true
    }
}
