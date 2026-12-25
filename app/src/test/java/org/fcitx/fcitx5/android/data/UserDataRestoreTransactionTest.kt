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
        "shared_prefs" to { base.resolve("data/shared_prefs") },
        "databases" to { base.resolve("data/databases") },
        "external" to { base.resolve("external") },
        "recently_used" to { base.resolve("files/recently_used") },
    )
    private val journal get() = base.resolve("files/.user-data-restore")
    private val transaction get() = UserDataRestoreTransaction(journal, roots, current)

    private fun root(section: String) = roots.getValue(section)()!!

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
        assertEquals("prefs", root("shared_prefs").resolve("$current" + "_preferences.xml").readText())
        assertEquals("{\"icon\":\"file:button_icons/a.png\"}", root("external").resolve("config/ButtonsLayout.json").readText())
        assertEquals("legacy", root("recently_used").resolve("items").readText())
    }

    private fun seed() {
        root("shared_prefs").apply { mkdirs(); resolve("old.xml").writeText("old prefs") }
        root("databases").apply {
            mkdirs(); resolve("main.db").writeText("old db")
            resolve("main.db-wal").writeText("old wal")
            resolve("main.db-shm").writeText("old shm")
            resolve("main.db-journal").writeText("old journal")
        }
        root("external").apply { mkdirs(); resolve("old.txt").writeText("old external") }
        root("recently_used").apply { mkdirs(); resolve("old").writeText("old recent") }
    }

    private fun assertSeedRestored() {
        assertEquals("old prefs", root("shared_prefs").resolve("old.xml").readText())
        assertEquals("old db", root("databases").resolve("main.db").readText())
        assertEquals("old wal", root("databases").resolve("main.db-wal").readText())
        assertEquals("old shm", root("databases").resolve("main.db-shm").readText())
        assertEquals("old journal", root("databases").resolve("main.db-journal").readText())
        assertEquals("old external", root("external").resolve("old.txt").readText())
        assertEquals("old recent", root("recently_used").resolve("old").readText())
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
        assertEquals("new db", root("databases").resolve("main.db").readText())
        assertFalse(root("databases").resolve("main.db-wal").exists())
        assertFalse(root("databases").resolve("main.db-shm").exists())
        assertFalse(root("databases").resolve("main.db-journal").exists())
    }

    @Test fun interruptedRestoreRecoversAndCommittedJournalCleans() {
        seed()
        journal.resolve("snapshot/databases").mkdirs()
        root("databases").resolve("main.db")
            .copyTo(journal.resolve("snapshot/databases/main.db"))
        journal.resolve("manifest.json").writeText(
            """[
                {"path":"databases/main.db","directory":false,"existed":true},
                {"path":"external/new-dir","directory":true,"existed":false},
                {"path":"external/new-dir/new-file","directory":false,"existed":false}
            ]""".trimIndent(),
        )
        journal.resolve("state").writeText("IN_PROGRESS")
        root("databases").resolve("main.db").writeText("partial")
        root("external").resolve("new-dir").apply {
            mkdirs()
            resolve("new-file").writeText("partial")
        }

        transaction.recoverInterruptedRestoreIfNeeded()
        assertSeedRestored()
        assertFalse(root("external").resolve("new-dir").exists())

        journal.mkdirs()
        journal.resolve("state").writeText("COMMITTED")
        journal.resolve("leftover").writeText("x")
        transaction.recoverInterruptedRestoreIfNeeded()
        assertFalse(journal.exists())
    }

    @Test fun startupReadsTheRestoredPreferenceValueFirst() {
        seed()
        val prefs = root("shared_prefs")
        val snapshot = journal.resolve("snapshot/shared_prefs/first.xml")
        snapshot.parentFile!!.mkdirs()
        snapshot.writeText("before interrupted restore")
        journal.resolve("manifest.json").writeText(
            """[{"path":"shared_prefs/first.xml","directory":false,"existed":true}]""",
        )
        journal.resolve("state").writeText("IN_PROGRESS")
        prefs.resolve("first.xml").writeText("partial restore")

        val firstRead = initializeAfterRestoreRecovery(
            isDirectBootMode = false,
            recoverInterruptedRestore = transaction::recoverInterruptedRestoreIfNeeded,
            initialize = { prefs.resolve("first.xml").readText() },
        )

        assertEquals("before interrupted restore", firstRead)
        assertFalse(journal.exists())
    }

    @Test fun normalStartupWithNoJournalDoesNotResolveExternalStorage() {
        var externalLookups = 0
        var preferenceReads = 0
        val preferences = initializeAfterRestoreRecovery(
            isDirectBootMode = false,
            recoverInterruptedRestore = {
                recoverIfRestoreJournalExists(journal) {
                    UserDataRestoreTransaction(
                        journal,
                        linkedMapOf(
                            "shared_prefs" to { root("shared_prefs") },
                            "databases" to { root("databases") },
                            "external" to { externalLookups++; null },
                            "recently_used" to { root("recently_used") },
                        ),
                        current,
                    ).recoverInterruptedRestoreIfNeeded()
                }
            },
            initialize = { preferenceReads++; "normal startup" },
        )

        assertEquals("normal startup", preferences)
        assertEquals(1, preferenceReads)
        assertEquals(0, externalLookups)
    }

    @Test fun directBootSkipsCredentialEncryptedRestoreRecovery() {
        var recoveryCalls = 0
        val initialization = initializeAfterRestoreRecovery(
            isDirectBootMode = true,
            recoverInterruptedRestore = { recoveryCalls++ },
            initialize = { "device-protected preferences" },
        )

        assertEquals("device-protected preferences", initialization)
        assertEquals(0, recoveryCalls)
    }

    @Test fun failedRecoveryPreventsTheFirstPreferenceRead() {
        var preferenceReads = 0
        val failure = runCatching {
            initializeAfterRestoreRecovery(
                isDirectBootMode = false,
                recoverInterruptedRestore = { error("restore snapshot unavailable") },
                initialize = { preferenceReads++; "preferences" },
            )
        }

        assertTrue(failure.isFailure)
        assertEquals(0, preferenceReads)
    }

    @Test fun unavailableExternalTargetPreservesSnapshotForLaterRecovery() {
        seed()
        val prefs = root("shared_prefs")
        val snapshot = journal.resolve("snapshot/shared_prefs/first.xml")
        snapshot.parentFile!!.mkdirs()
        snapshot.writeText("old prefs")
        journal.resolve("manifest.json").writeText(
            """[
                {"path":"shared_prefs/first.xml","directory":false,"existed":true},
                {"path":"external/old.txt","directory":false,"existed":true}
            ]""".trimIndent(),
        )
        journal.resolve("snapshot/external").mkdirs()
        root("external").resolve("old.txt").copyTo(journal.resolve("snapshot/external/old.txt"))
        journal.resolve("state").writeText("IN_PROGRESS")
        prefs.resolve("first.xml").writeText("partial prefs")
        root("external").resolve("old.txt").writeText("partial external")

        val unavailable = UserDataRestoreTransaction(
            journal,
            linkedMapOf(
                "shared_prefs" to { root("shared_prefs") },
                "databases" to { root("databases") },
                "external" to { null },
                "recently_used" to { root("recently_used") },
            ),
            current,
        )
        assertTrue(runCatching { unavailable.recoverInterruptedRestoreIfNeeded() }.isFailure)
        assertEquals("partial prefs", prefs.resolve("first.xml").readText())
        assertEquals("partial external", root("external").resolve("old.txt").readText())
        assertEquals("IN_PROGRESS", journal.resolve("state").readText())
        assertEquals("old prefs", snapshot.readText())

        transaction.recoverInterruptedRestoreIfNeeded()
        assertEquals("old prefs", prefs.resolve("first.xml").readText())
        assertEquals("old external", root("external").resolve("old.txt").readText())
        assertFalse(journal.exists())
    }
}
