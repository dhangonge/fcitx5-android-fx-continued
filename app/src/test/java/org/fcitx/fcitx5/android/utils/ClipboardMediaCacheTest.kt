/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipboardMediaCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val root get() = File(temp.root, ClipboardMediaCache.DIRECTORY)
    private val first = ByteArray(16385) { it.toByte() }
    private val second = first.copyOf().apply { this[lastIndex]++ }

    private fun copy(bytes: ByteArray, name: String = "截图.png") =
        bytes.inputStream().use { ClipboardMediaCache.copy(temp.root, name, it) }

    @Test
    fun onlyContentAddressedFilesCanAliasRetainedMedia() {
        val path = copy(first).relativeTo(root).path
        assertTrue(ClipboardMediaCache.hasContentKey(path))
        assertFalse(ClipboardMediaCache.hasContentKey("截图.png"))
        assertFalse(ClipboardMediaCache.hasContentKey("g".repeat(64) + "/截图.png"))
        assertFalse(ClipboardMediaCache.hasContentKey(path.substringBefore('/') + "/"))
        assertFalse(ClipboardMediaCache.hasContentKey("$path/other"))
    }

    @Test
    fun sameNameAndLengthNeverChangeAnEarlierUri() {
        val old = copy(first)
        val fresh = copy(second)
        assertNotEquals(old, fresh)
        assertEquals("截图.png", old.name)
        assertEquals(old.name, fresh.name)
        assertArrayEquals(first, old.readBytes())
        assertArrayEquals(second, fresh.readBytes())
        assertEquals(old, copy(first))
        assertEquals(fresh, ClipboardMediaCache.save(temp.root, "截图.png", second))
        assertEquals(2, root.walk().count(File::isFile))
    }

    @Test
    fun existingFlatFilesAreReusedButNeverOverwritten() {
        assertTrue(root.mkdirs())
        val legacy = File(root, "old.png").apply { writeBytes(first) }
        assertEquals(legacy, copy(first, legacy.name))
        val fresh = ClipboardMediaCache.save(temp.root, legacy.name, second)
        assertNotEquals(legacy, fresh)
        assertArrayEquals(first, legacy.readBytes())
        assertTrue(legacy.delete())
        assertEquals(fresh, copy(second, legacy.name))
        assertFalse(legacy.exists())
    }

    @Test
    fun partialReadsLeaveNoTemporaryFilesOrBrokenHistory() {
        val old = copy(first)
        val interrupted = object : InputStream() {
            private var count = 0
            override fun read(): Int {
                if (count++ < 10) return 0
                throw IOException("source no longer readable")
            }
        }
        try {
            ClipboardMediaCache.copy(temp.root, old.name, interrupted)
            fail("An interrupted copy must fail")
        } catch (_: IOException) {
            assertEquals(listOf(old), temp.root.walk().filter(File::isFile).toList())
            assertArrayEquals(first, old.readBytes())
        }
    }

    @Test
    fun concurrentLocalAndRemoteWritersOnlyInstallCompleteFiles() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val results = (0 until 16).map { index ->
                pool.submit<File> {
                    val bytes = if (index % 2 == 0) first else second
                    if (index % 4 < 2) copy(bytes)
                    else ClipboardMediaCache.save(temp.root, "截图.png", bytes)
                }
            }.map { it.get(10, TimeUnit.SECONDS) }
            results.forEachIndexed { index, file ->
                assertArrayEquals(if (index % 2 == 0) first else second, file.readBytes())
            }
            assertEquals(2, results.distinct().size)
            assertEquals(2, temp.root.walk().count(File::isFile))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun cleanupPreservesMoreThan32ActiveEntriesAndBoundsUnusedCopies() {
        val active = (0 until 40).map { copy(first, "photo-$it.png") }
        val unused = (0 until 48).map { copy(byteArrayOf(it.toByte())) }
        ClipboardMediaCache.prune(temp.root, active.mapTo(hashSetOf()) { it.relativeTo(root).path })
        assertTrue(active.all(File::isFile))
        assertEquals(32, unused.count(File::isFile))
        assertTrue(root.listFiles()!!.all { !it.listFiles().isNullOrEmpty() })
    }

    @Test
    fun filenamesRemainInsideTheCacheAndKeepTheirExtension() {
        val image = copy(first, "folder/subfolder\\测试图.png")
        assertEquals("测试图.png", image.name)
        assertEquals(root, image.canonicalFile.parentFile?.parentFile)
        assertEquals(root, copy(second, "..").canonicalFile.parentFile?.parentFile)
        val longName = copy(first, "截图".repeat(80) + ".png")
        assertEquals("png", longName.extension)
        assertTrue(longName.name.toByteArray().size <= 255)
    }
}
