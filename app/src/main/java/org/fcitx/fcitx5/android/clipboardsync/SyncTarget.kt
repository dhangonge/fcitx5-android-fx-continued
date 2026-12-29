/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient.ServerBackend

/** A single settings snapshot keeps the address, account and transport together during IO. */
internal class SyncTarget private constructor(
    val profileKey: String,
    val address: String,
    val username: String,
    val password: String
) {
    val backend = ServerBackend.fromProfileType(profileKey)
    val identity = HashUtils.sha256("${profileKey.length}:$profileKey${address.length}:$address$username")

    fun matches(other: SyncTarget) = identity == other.identity && password == other.password

    companion object {
        // The old UI seeded these example addresses before it stored a profile type.
        private fun legacyProfile(address: String) = when (address) {
            "", "http://192.168.10.45:5033" -> "syncclipboard"
            "http://192.168.10.45:8899" -> "oneclip"
            "http://192.168.10.45:8080" -> "clipcascade"
            else -> "custom"
        }

        fun read(settings: Map<String, *>): SyncTarget {
            fun value(key: String) = (settings[key] as? String).orEmpty()
            val selected = value("server_profile_type")
            // Only migrate a per-profile address if no explicit selection has been saved.
            val address = when {
                "server_address" in settings -> value("server_address")
                selected.isNotBlank() -> value("server_address_$selected")
                else -> ""
            }.trim()
            val profile = selected.ifBlank { legacyProfile(address) }
            val oneClip = profile == "oneclip"
            return SyncTarget(
                profile, address,
                value("username_$profile").ifBlank { if (oneClip) "" else "admin" },
                value("password_$profile").ifBlank { if (oneClip) "" else "admin123" }
            )
        }
    }
}

@Serializable
internal class PendingUploadEntry(
    val content: String,
    // Older queues have no destination. Never guess one from the settings at startup.
    val target: String? = null,
    val enqueuedAt: Long = System.currentTimeMillis()
)

internal class PendingUploads {
    private val entries = mutableListOf<PendingUploadEntry>()

    fun restore(saved: List<PendingUploadEntry>) {
        entries.clear()
        entries.addAll(saved.takeLast(LIMIT))
    }

    fun snapshot() = entries.toList()

    fun enqueue(target: SyncTarget, content: String): PendingUploadEntry? {
        if (content.isBlank() || target.address.isBlank()) return null
        entries.removeAll { it.target == target.identity && it.content == content }
        val entry = PendingUploadEntry(content, target.identity)
        entries.add(entry)
        if (entries.size > LIMIT) entries.removeAt(0)
        return entry
    }

    fun next(target: SyncTarget, only: PendingUploadEntry? = null): PendingUploadEntry? =
        entries.firstOrNull { it.target == target.identity && (only == null || it === only) }

    fun complete(entry: PendingUploadEntry) = entries.remove(entry)

    fun acknowledge(target: SyncTarget, content: String) =
        entries.removeAll { it.target == target.identity && it.content == content }

    private companion object {
        const val LIMIT = 50
    }
}
