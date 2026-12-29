/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.clipboardsync.network.ClipboardData
import org.fcitx.fcitx5.android.clipboardsync.network.IncomingFile
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient

/** Accessed under the service's fetch mutex. A failed history import keeps its local URI. */
internal class RemoteClipboardPull {
    private class SavedFile(
        val target: String,
        val directory: String?,
        val revision: String,
        val item: ClipboardData
    )

    private var revisions: Map<String, String> = emptyMap()
    private var pending: SavedFile? = null

    fun restore(encoded: String) {
        // Legacy profile|address keys do not identify an account.
        revisions = Json.decodeFromString<Map<String, String>>(encoded).filterKeys { '|' !in it }
        pending = null
    }

    fun fetch(
        target: SyncTarget,
        directory: String?,
        canRead: (String) -> Boolean,
        save: IncomingFile,
        filter: SyncFilterPrefs.State = SyncFilterPrefs.State(),
        accept: (ClipboardData) -> Boolean
    ): SyncClient.FetchResult {
        val retry = pending?.takeIf {
            it.target == target.identity && it.directory == directory && canRead(it.item.text)
        }
        var savedUri: String? = null
        val result = SyncClient.fetchClipboard(
            save = { name, bytes, mime -> save(name, bytes, mime).also { savedUri = it } },
            serverUrl = target.address,
            username = target.username,
            pass = target.password,
            backend = target.backend,
            lastRevision = retry?.revision ?: revisions[target.identity],
            filter = filter,
            preDownloadFilter = accept
        )

        // A new selection supersedes a failed import, even if the new item is filtered out.
        val retryItem = if (result.unchanged) {
            retry?.item?.takeIf { accept(it) && filter.accepts(it) }
        } else null
        val saved = retryItem ?: result.item?.takeIf { it.text.isNotBlank() && it.text == savedUri }
        pending = if (saved != null && result.revision != null) {
            SavedFile(target.identity, directory, result.revision, saved)
        } else null
        return if (retryItem == null) result else result.copy(item = retryItem, unchanged = false)
    }

    fun complete(target: SyncTarget, result: SyncClient.FetchResult, persist: (String) -> Unit) {
        val key = target.identity
        val revision = result.revision
        if (revisions[key] != revision) {
            val next = if (revision == null) revisions - key else revisions + (key to revision)
            persist(Json.encodeToString(next))
            revisions = next
        }
        pending = null
    }
}
