/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils

@Serializable
internal data class RecentUploadedFile(
    val target: String,
    val hash: String,
    val size: Long,
    val uploadedAt: Long = System.currentTimeMillis()
) {
    fun matches(destination: String, remoteHash: String, name: String?, remoteSize: Long?): Boolean {
        if (destination != target || remoteHash.isBlank()) return false
        if (remoteSize != null && remoteSize > 0 && size != remoteSize) return false
        return hash.equals(remoteHash, ignoreCase = true) ||
            (!name.isNullOrBlank() && HashUtils.fileHashFromDigest(name, hash).equals(remoteHash, ignoreCase = true))
    }
}

/** Uploads run under the drain mutex. Server events may arrive before the HTTP response. */
internal class UploadEchoes(private val now: () -> Long = System::currentTimeMillis) {
    @Volatile private var sending: RecentUploadedFile? = null
    @Volatile private var history = emptyList<RecentUploadedFile>()

    fun restore(files: List<RecentUploadedFile>) {
        val cutoff = now() - TTL_MS
        history = files.filter { it.uploadedAt >= cutoff }.takeLast(LIMIT)
    }

    fun snapshot() = history

    suspend fun upload(target: String, send: suspend ((ByteArray) -> Unit) -> Unit): RecentUploadedFile? {
        try {
            send { bytes ->
                sending = RecentUploadedFile(target, HashUtils.sha256(bytes), bytes.size.toLong(), now())
            }
            val file = sending?.copy(uploadedAt = now()) ?: return null
            val cutoff = file.uploadedAt - TTL_MS
            history = history.filter {
                it.uploadedAt >= cutoff && (it.target != target || it.hash != file.hash)
            }.takeLast(LIMIT - 1) + file
            return file
        } finally {
            sending = null
        }
    }

    fun matches(target: String, hash: String, name: String?, size: Long?): Boolean {
        if (sending?.matches(target, hash, name, size) == true) return true
        val cutoff = now() - TTL_MS
        return history.any { it.uploadedAt >= cutoff && it.matches(target, hash, name, size) }
    }

    fun matches(target: String, bytes: ByteArray): Boolean {
        val size = bytes.size.toLong()
        val cutoff = now() - TTL_MS
        val possibleMatch = sending != null || history.any {
            it.target == target && it.size == size && it.uploadedAt >= cutoff
        }
        if (!possibleMatch) return false
        return matches(target, HashUtils.sha256(bytes), null, size)
    }

    private companion object {
        const val TTL_MS = 10 * 60 * 1000L
        const val LIMIT = 64
    }
}

internal object SyncMedia {
    const val SENT = "sync_media_sent_bytes"
    const val RECEIVED = "sync_media_received_bytes"

    @Synchronized
    fun add(prefs: SharedPreferences, key: String, bytes: Long) {
        if (bytes > 0) prefs.edit().putLong(key, prefs.getLong(key, 0L) + bytes).apply()
    }
}
