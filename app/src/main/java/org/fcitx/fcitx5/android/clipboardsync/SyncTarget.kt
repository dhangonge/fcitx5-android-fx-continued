/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient.ServerBackend
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContent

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

        const val MIGRATION_VERSION_KEY = "credential_migration_version"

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
            val legacy = (settings[MIGRATION_VERSION_KEY] as? Int ?: 0) < 1
            // Global account fields used to mirror the last profile. Only an installation
            // predating per-profile accounts can safely use them as its sole account.
            val singleAccount = legacy && settings.keys.none {
                it.startsWith("username_") || it.startsWith("password_")
            }
            return forProfile(settings, profile, address, singleAccount)
        }

        fun select(settings: Map<String, *>, profile: String, address: String): SyncTarget =
            forProfile(settings, profile, address.trim(), false)

        private fun forProfile(
            settings: Map<String, *>,
            profile: String,
            address: String,
            singleAccount: Boolean
        ): SyncTarget {
            fun account(key: String) = settings["${key}_$profile"] as? String
                ?: if (singleAccount) settings[key] as? String else null

            val username = account("username")
            val password = account("password")
            val oneClip = profile == "oneclip"
            return SyncTarget(
                profile, address,
                if (oneClip) username.orEmpty() else username ?: "admin",
                if (oneClip) password.orEmpty() else password ?: "admin123"
            )
        }

        fun legacyAccountChanges(settings: Map<String, *>): Map<String, String> {
            if ((settings[MIGRATION_VERSION_KEY] as? Int ?: 0) >= 1) return emptyMap()
            val target = read(settings)
            return buildMap {
                put("username_${target.profileKey}", target.username)
                put("password_${target.profileKey}", target.password)
                // Drop the placeholders seeded by the first multi-profile UI.
                if ((get("username_oneclip") ?: settings["username_oneclip"]) == "admin") {
                    put("username_oneclip", "")
                }
                val oneClipPassword = get("password_oneclip") ?: settings["password_oneclip"]
                if (oneClipPassword == "123456" || oneClipPassword == "admin123") {
                    put("password_oneclip", "")
                }
                if ((get("password_clipcascade") ?: settings["password_clipcascade"]) == "123456") {
                    put("password_clipcascade", "admin123")
                }
            }
        }
    }
}

/** A delayed Android clipboard notification can outlive the selected server or account. */
internal class ClipboardUploadSession private constructor(
    val target: SyncTarget,
    private val startedAt: Long
) {
    // ClipDescription only includes a copy timestamp from Android 8 onwards.
    fun accepts(copiedAt: Long?) = copiedAt == null || copiedAt > startedAt

    companion object {
        const val ENABLED_KEY = "quick_sync"

        fun refresh(
            current: ClipboardUploadSession?,
            settings: Map<String, *>,
            now: Long
        ): ClipboardUploadSession? {
            if (settings[ENABLED_KEY] != true) return null
            val target = SyncTarget.read(settings)
            if (target.address.isBlank()) return null
            if (current != null && current.target.matches(target)) return current
            return ClipboardUploadSession(target, now)
        }
    }
}

@Serializable
internal class PendingUploadEntry(
    val content: String,
    // Older queues have no destination. Never guess one from the settings at startup.
    val target: String? = null,
    val enqueuedAt: Long = System.currentTimeMillis(),
    // Old queues did not distinguish a typed path from an actual document.
    val attachment: Boolean? = null
) {
    fun toClipboardContent(): ClipboardContent? {
        val uri = ClipboardContent.isDocumentUri(content)
        if ((attachment == null && uri) || (attachment == true && !uri)) return null
        return ClipboardContent(content, attachment == true)
    }

    fun matches(target: SyncTarget, item: ClipboardContent) =
        this.target == target.identity && toClipboardContent() == item
}

internal class PendingUploads {
    private val entries = mutableListOf<PendingUploadEntry>()

    fun restore(saved: List<PendingUploadEntry>) {
        entries.clear()
        entries.addAll(saved.takeLast(LIMIT))
    }

    fun snapshot() = entries.toList()

    fun enqueue(target: SyncTarget, item: ClipboardContent): PendingUploadEntry? {
        if (item.text.isBlank() || target.address.isBlank()) return null
        if (item.attachment && !ClipboardContent.isDocumentUri(item.text)) return null
        entries.removeAll { it.matches(target, item) }
        val entry = PendingUploadEntry(item.text, target.identity, attachment = item.attachment)
        entries.add(entry)
        if (entries.size > LIMIT) entries.removeAt(0)
        return entry
    }

    fun next(target: SyncTarget, only: PendingUploadEntry? = null): PendingUploadEntry? =
        entries.firstOrNull {
            it.target == target.identity && (only == null || it === only) &&
                it.toClipboardContent() != null
        }

    fun complete(entry: PendingUploadEntry) = entries.remove(entry)

    fun acknowledge(target: SyncTarget, item: ClipboardContent) =
        entries.removeAll { it.matches(target, item) }

    private companion object {
        const val LIMIT = 50
    }
}
