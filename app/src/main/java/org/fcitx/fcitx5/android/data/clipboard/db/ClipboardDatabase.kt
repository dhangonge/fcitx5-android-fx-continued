/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ClipboardEntry::class, ClipboardGroup::class, ClipboardMembership::class, HiddenClipboardCategory::class
    ],
    version = 9,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8, spec = ClipboardDatabase.MarkAttachments::class),
        AutoMigration(from = 8, to = 9)
    ]
)
abstract class ClipboardDatabase : RoomDatabase() {
    abstract fun clipboardDao(): ClipboardDao

    class MarkAttachments : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            // Preserve staged documents, including .txt files. A bare text path is ambiguous.
            db.execSQL(
                "UPDATE clipboard SET attachment=1 " +
                    "WHERE (text GLOB 'content://*' OR text GLOB 'file://*') " +
                    "AND (type NOT IN ('text/plain', 'text/html') OR text GLOB 'content://*.fileprovider/clipboard_shared/*')"
            )
        }
    }
}
