/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "clipboard_group", indices = [Index(value = ["name"], unique = true)])
data class ClipboardGroup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val position: Int
)

@Entity(
    tableName = "clipboard_membership",
    primaryKeys = ["groupId", "entryId"],
    indices = [Index("entryId")],
    foreignKeys = [
        ForeignKey(
            entity = ClipboardGroup::class, parentColumns = ["id"], childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ClipboardEntry::class, parentColumns = ["id"], childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ClipboardMembership(val groupId: Long, val entryId: Int)

@Entity(tableName = "clipboard_hidden_category")
data class HiddenClipboardCategory(@PrimaryKey val name: String)
