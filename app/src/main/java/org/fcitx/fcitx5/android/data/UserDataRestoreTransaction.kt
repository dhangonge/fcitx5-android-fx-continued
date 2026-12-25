/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** A small file transaction used by cross-variant restore. */
internal class UserDataRestoreTransaction(
    private val journal: File,
    // Resolve roots only as needed and preflight all recovery destinations before mutation.
    private val targets: Map<String, () -> File?>,
    private val currentPackage: String,
) {
    @Serializable
    private data class Entry(val path: String, val directory: Boolean, val existed: Boolean)

    private val marker = journal.resolve("state")
    private val manifest = journal.resolve("manifest.json")
    private val snapshot = journal.resolve("snapshot")
    private val sidecars = listOf("-wal", "-shm", "-journal")
    private val iconPath = Regex(""""file:[^"]*?button_icons/([^"/]+)"""")

    private fun target(path: String): File {
        val section = path.substringBefore('/')
        val root = targets.getValue(section)()
            ?: throw IOException("Restore target is unavailable for $section")
        val relative = path.substringAfter('/', "")
        require(relative.isEmpty() || relative.split('/').none { it.isEmpty() || it == "." || it == ".." })
        val file = root.resolve(relative)
        require(file.canonicalFile == root.canonicalFile.resolve(relative))
        return file
    }

    private fun plan(root: File, exportedPackage: String): Map<String, File?> {
        require(root.isDirectory)
        val files = linkedMapOf<String, File?>()
        for (section in targets.keys) {
            val source = root.resolve(section)
            if (!source.exists()) continue
            require(source.isDirectory) { "Invalid restore section: $section" }
            files[section] = source
            source.walkTopDown().forEach { file ->
                var name = file.relativeTo(source).path
                if (name.isNotEmpty()) {
                    require(name.split(File.separatorChar).none { it == ".." })
                    require(file.isDirectory || file.isFile && file.canRead())
                    if (section == "shared_prefs" && name.endsWith("_preferences.xml")) {
                        if (name != "${exportedPackage}_preferences.xml") return@forEach
                        name = "${currentPackage}_preferences.xml"
                    }
                    val path = "$section/$name"
                    val dest = target(path)
                    require(!dest.exists() || dest.isDirectory == file.isDirectory) { "Incompatible $path" }
                    files[path] = file
                }
            }
        }
        for (path in files.keys.toList()) {
            if (!path.startsWith("databases/") || files[path]?.isFile != true) continue
            val suffix = sidecars.firstOrNull { path.endsWith(it) }
            if (suffix != null) {
                require(files[path.removeSuffix(suffix)]?.isFile == true) { "Orphan database sidecar" }
            } else for (ext in sidecars) {
                if (path + ext !in files && target(path + ext).isFile) files[path + ext] = null
            }
        }
        return files
    }

    fun restore(root: File, exportedPackage: String, afterSection: (String) -> Unit = {}) {
        recoverInterruptedRestoreIfNeeded()
        val files = plan(root, exportedPackage)
        if (files.isEmpty()) return
        ensureDirectory(requireNotNull(journal.parentFile))
        check(journal.mkdir()) { "Cannot create restore journal" }
        try {
            val entries = files.map { (path, source) ->
                val dest = target(path)
                if (dest.isFile) copy(dest, snapshot.resolve(path))
                Entry(path, source?.isDirectory == true, dest.exists())
            }
            writeSynced(manifest, Json.encodeToString(entries))
            mark("IN_PROGRESS")
            for (section in targets.keys) {
                for ((path, source) in files) {
                    if (path.substringBefore('/') != section) continue
                    val dest = target(path)
                    when {
                        source == null -> remove(dest)
                        source.isDirectory -> ensureDirectory(dest)
                        path == "external/config/ButtonsLayout.json" -> writeSynced(
                            dest,
                            iconPath.replace(source.readText()) {
                                "\"file:button_icons/${it.groupValues[1]}\""
                            },
                        )
                        else -> copy(source, dest)
                    }
                }
                afterSection(section)
            }
            mark("COMMITTED")
        } catch (failure: Throwable) {
            try {
                recoverInterruptedRestoreIfNeeded()
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
        journal.deleteRecursively()
    }

    fun recoverInterruptedRestoreIfNeeded() {
        if (!journal.exists()) return
        when (if (marker.exists()) marker.readText() else null) {
            "IN_PROGRESS" -> {
                val entries = Json.decodeFromString<List<Entry>>(manifest.readText())
                val destinations = entries.map { it to target(it.path) }
                for ((entry, destination) in destinations.asReversed()) {
                    if (!entry.existed && !entry.directory) remove(destination)
                }
                for ((entry, destination) in destinations) {
                    if (entry.existed && !entry.directory) {
                        copy(snapshot.resolve(entry.path), destination)
                    }
                }
                for ((entry, destination) in destinations.asReversed()) {
                    if (!entry.existed && entry.directory) remove(destination)
                }
                remove(marker)
            }
            null, "COMMITTED" -> Unit
            else -> throw IOException("Unknown restore journal state")
        }
        check(journal.deleteRecursively()) { "Cannot clear restore journal" }
    }

    private fun mark(state: String) {
        val next = journal.resolve("state.tmp")
        writeSynced(next, state)
        check(next.renameTo(marker)) { "Cannot publish restore state $state" }
    }

    private fun writeSynced(file: File, value: String) {
        ensureDirectory(requireNotNull(file.parentFile))
        file.outputStream().use { output ->
            output.write(value.toByteArray())
            output.fd.sync()
        }
    }

    private fun copy(source: File, dest: File) {
        ensureDirectory(requireNotNull(dest.parentFile))
        source.inputStream().use { input ->
            dest.outputStream().use { output ->
                check(input.copyTo(output) == source.length()) { "Incomplete copy of ${source.name}" }
                output.fd.sync()
            }
        }
    }

    private fun ensureDirectory(dir: File) {
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create $dir" }
    }

    private fun remove(file: File) {
        check(!file.exists() || file.delete()) { "Cannot remove $file" }
    }
}

internal inline fun <T> initializeAfterRestoreRecovery(
    isDirectBootMode: Boolean,
    recoverInterruptedRestore: () -> Unit,
    initialize: () -> T,
): T {
    if (!isDirectBootMode) recoverInterruptedRestore()
    return initialize()
}

internal inline fun recoverIfRestoreJournalExists(journal: File, recover: () -> Unit) {
    if (journal.exists()) recover()
}
