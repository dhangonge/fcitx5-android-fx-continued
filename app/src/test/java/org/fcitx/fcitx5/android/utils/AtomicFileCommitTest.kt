/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtomicFileCommitTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun replacesExistingFile() {
        val file = folder.newFile("layout.json").apply { writeText("old") }
        AtomicFileCommit.writeText(file, "new")
        assertEquals("new", file.readText())
        assertEquals(listOf(file.name), folder.root.list()!!.toList())
    }

    @Test fun readFailureLeavesOriginalBytesAndNoTempFile() {
        val original = byteArrayOf(0, -1, 5)
        val file = folder.newFile("layout.json").apply { writeBytes(original) }
        val source = object : InputStream() {
            var first = true
            override fun read(): Int {
                if (!first) throw IOException("read failed")
                first = false
                return 7
            }
        }
        assertThrows(IOException::class.java) {
            AtomicFileCommit.write(file) { output -> source.use { it.copyTo(output) } }
        }
        assertArrayEquals(original, file.readBytes())
        assertEquals(listOf(file.name), folder.root.list()!!.toList())
    }

    @Test fun rejectsEmptyOverwriteBeforeCommittingAnyFiles() {
        val first = folder.newFile("first").apply { writeText("original") }
        val last = folder.newFile("last").apply { writeText("preserve") }
        assertThrows(IOException::class.java) {
            AtomicFileCommit.batch {
                stage(first) { it.write(1) }
                stage(last, allowEmpty = true) { }
            }
        }
        assertEquals("original", first.readText())
        assertEquals("preserve", last.readText())
        assertEquals(2, folder.root.list()!!.size)
    }

    @Test fun fallsBackWhenRenameCannotOverwrite() {
        val file = folder.newFile("theme").apply { writeText("old") }
        AtomicFileCommit.transact({ source, target -> !target.exists() && source.renameTo(target) }) {
            stage(file) { it.write("new".toByteArray()) }
        }
        assertEquals("new", file.readText())
        assertEquals(listOf(file.name), folder.root.list()!!.toList())
    }

    @Test fun failedInstallRestoresReplacedFilesAndRemovesNewEntries() {
        val first = folder.newFile("first").apply { writeText("old first") }
        val last = folder.newFile("last").apply { writeText("old last") }
        val added = File(folder.root, "new/added")
        assertThrows(IOException::class.java) {
            AtomicFileCommit.transact({ source, target ->
                if (target.name == last.name && source.readText() == "replacement") false
                else source.renameTo(target)
            }) {
                stage(first) { it.write("replacement".toByteArray()) }
                stage(added) { it.write("added".toByteArray()) }
                stage(last) { it.write("replacement".toByteArray()) }
            }
        }
        assertEquals("old first", first.readText())
        assertEquals("old last", last.readText())
        assertEquals(setOf("first", "last"), folder.root.list()!!.toSet())
    }
}
