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

internal object SyncMedia {
    const val SENT = "sync_media_sent_bytes"
    const val RECEIVED = "sync_media_received_bytes"

    @Synchronized
    fun add(prefs: SharedPreferences, key: String, bytes: Long) {
        if (bytes > 0) prefs.edit().putLong(key, prefs.getLong(key, 0L) + bytes).apply()
    }
}
