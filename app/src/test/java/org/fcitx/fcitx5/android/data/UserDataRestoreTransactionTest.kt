/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.utils.extract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserDataRestoreTransactionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val base get() = tmp.root
    private val current get() = "org.fcitx.fcitx5.android.fx"
    private val roots get() = linkedMapOf(
        "shared_prefs" to base.resolve("data/shared_prefs"),
        "databases" to base.resolve("data/databases"),
        "external" to base.resolve("external"),
        "recently_used" to base.resolve("files/recently_used"),
    )
    private val journal get() = base.resolve("files/.user-data-restore")
    private val transaction get() = UserDataRestoreTransaction(journal, roots, current)

    private fun zip(vararg entries: Pair<String, String>): File {
        val file = base.resolve("input.zip")
        ZipOutputStream(file.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("metadata.json"))
            out.write(Json.encodeToString(UserDataManager.Metadata.serializer(), UserDataManager.Metadata(
                "org.fcitx.fcitx5.android", 1, "1", 1,
            )).toByteArray())
            entries.forEach { (name, content) ->
                out.putNextEntry(ZipEntry(name))
                out.write(content.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    private fun restore(file: File, after: (String) -> Unit = {}) {
        val extracted = base.resolve("extracted").apply { mkdirs() }
        java.util.zip.ZipInputStream(file.inputStream()).use { input -> input.extract(extracted) }
        transaction.restore(extracted, "org.fcitx.fcitx5.android", after)
    }

    @Test fun crossVariantPrefsAndIconPathsAreRewritten() {
        val file = zip(
            "shared_prefs/org.fcitx.fcitx5.android_preferences.xml" to "prefs",
            "external/config/ButtonsLayout.json" to "{\"icon\":\"file:/old/app/button_icons/a.png\"}",
            "recently_used/items" to "legacy",
        )
        restore(file)
        assertEquals("prefs", roots.getValue("shared_prefs").resolve("$current" + "_preferences.xml").readText())
        assertEquals("{\"icon\":\"file:button_icons/a.png\"}", roots.getValue("external").resolve("config/ButtonsLayout.json").readText())
        assertEquals("legacy", roots.getValue("recently_used").resolve("items").readText())
    }

    private fun seed() {
        roots.getValue("shared_prefs").apply { mkdirs(); resolve("old.xml").writeText("old prefs") }
        roots.getValue("databases").apply {
            mkdirs(); resolve("main.db").writeText("old db")
            resolve("main.db-wal").writeText("old wal")
            resolve("main.db-shm").writeText("old shm")
            resolve("main.db-journal").writeText("old journal")
        }
        roots.getValue("external").apply { mkdirs(); resolve("old.txt").writeText("old external") }
        roots.getValue("recently_used").apply { mkdirs(); resolve("old").writeText("old recent") }
    }

    private fun assertSeedRestored() {
        assertEquals("old prefs", roots.getValue("shared_prefs").resolve("old.xml").readText())
        assertEquals("old db", roots.getValue("databases").resolve("main.db").readText())
        assertEquals("old wal", roots.getValue("databases").resolve("main.db-wal").readText())
        assertEquals("old shm", roots.getValue("databases").resolve("main.db-shm").readText())
        assertEquals("old journal", roots.getValue("databases").resolve("main.db-journal").readText())
        assertEquals("old external", roots.getValue("external").resolve("old.txt").readText())
        assertEquals("old recent", roots.getValue("recently_used").resolve("old").readText())
    }

    @Test fun databaseFailureRollsBackEverySection() {
        seed()
        val file = zip(
            "shared_prefs/new.xml" to "new prefs",
            "databases/main.db" to "new db",
            "external/new" to "new external",
        )
        val error = runCatching { restore(file) { if (it == "databases") error("database injection") } }
        assertTrue(error.isFailure)
        assertSeedRestored()
        assertFalse(journal.exists())
    }

    @Test fun externalFailureRollsBackEverySection() {
        seed()
        val file = zip("databases/main.db" to "new db", "external/new" to "new external")
        val error = runCatching { restore(file) { if (it == "external") error("external injection") } }
        assertTrue(error.isFailure)
        assertSeedRestored()
    }

    @Test fun databaseReplaceRemovesUnshippedWalAndShm() {
        seed()
        restore(zip("databases/main.db" to "new db"))
        assertEquals("new db", roots.getValue("databases").resolve("main.db").readText())
        assertFalse(roots.getValue("databases").resolve("main.db-wal").exists())
        assertFalse(roots.getValue("databases").resolve("main.db-shm").exists())
        assertFalse(roots.getValue("databases").resolve("main.db-journal").exists())
    }

    @Test fun interruptedRestoreRecoversAndCommittedJournalCleans() {
        seed()
        journal.resolve("snapshot/databases").mkdirs()
        roots.getValue("databases").resolve("main.db")
            .copyTo(journal.resolve("snapshot/databases/main.db"))
        journal.resolve("manifest.json").writeText(
            """[
                {"path":"databases/main.db","directory":false,"existed":true},
                {"path":"external/new-dir","directory":true,"existed":false},
                {"path":"external/new-dir/new-file","directory":false,"existed":false}
            ]""".trimIndent(),
        )
        journal.resolve("state").writeText("IN_PROGRESS")
        roots.getValue("databases").resolve("main.db").writeText("partial")
        roots.getValue("external").resolve("new-dir").apply {
            mkdirs()
            resolve("new-file").writeText("partial")
        }

        transaction.recoverInterruptedRestoreIfNeeded()
        assertSeedRestored()
        assertFalse(roots.getValue("external").resolve("new-dir").exists())

        journal.mkdirs()
        journal.resolve("state").writeText("COMMITTED")
        journal.resolve("leftover").writeText("x")
        transaction.recoverInterruptedRestoreIfNeeded()
        assertFalse(journal.exists())
    }
}
