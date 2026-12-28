/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

/** Metadata is captured once at registration. Invoking a disconnected plugin to sort
 * the remaining ones would interrupt every subsequent clipboard operation. */
internal class ClipboardTransformers<K : Any> {
    private data class Entry<K>(
        val key: K,
        val description: String,
        val priority: Int,
        val transform: (String) -> String?,
        val release: () -> Unit
    )

    @Volatile
    private var entries: List<Entry<K>> = emptyList()

    @Synchronized
    fun register(
        key: K,
        description: String,
        priority: Int,
        transform: (String) -> String?,
        acquire: () -> (() -> Unit)
    ) {
        if (description.isBlank() || entries.any { it.key == key || it.description == description }) return
        val entry = Entry(key, description, priority, transform, acquire())
        entries = (entries + entry).sortedWith(compareByDescending<Entry<K>> { it.priority }.thenBy { it.description })
    }

    @Synchronized
    fun remove(key: K) {
        val entry = entries.find { it.key == key } ?: return
        entries = entries - entry
        entry.release()
    }

    @Synchronized
    fun clear() {
        val previous = entries
        entries = emptyList()
        previous.forEach { it.release() }
    }

    fun transform(source: String, onFailure: (Exception) -> Unit): String {
        var result = source
        for (entry in entries) {
            try {
                result = entry.transform(result) ?: result
            } catch (e: Exception) {
                onFailure(e)
            }
        }
        return result
    }
}
