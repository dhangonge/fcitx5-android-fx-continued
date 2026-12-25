/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.voice.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ModelDirectoryCommitterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root
    private val target get() = root.resolve("sense")
    private val backup get() = root.resolve(".bak.sense")

    private fun stage(version: String) = ModelDirectoryCommitter.staging(root).resolve("sense").apply {
        check(mkdir())
        resolve("tokens.txt").writeText(version)
        resolve("model.onnx").writeText(version)
    }

    private fun install(version: String) = ModelDirectoryCommitter.commit(root, "sense", stage(version))

    @Test fun firstInstall() {
        install("one")
        assertEquals("one", target.resolve("model.onnx").readText())
    }

    @Test fun upgradeRemovesBackup() {
        install("one")
        install("two")
        assertFalse(backup.exists())
        assertEquals("two", target.resolve("model.onnx").readText())
    }

    @Test fun failedRecheckRestoresPreviousVersion() {
        install("one")
        val source = stage("two")
        val failure = runCatching {
            ModelDirectoryCommitter.commit(root, "sense", source) { it != target }
        }
        assertTrue(failure.isFailure)
        assertEquals("one", target.resolve("model.onnx").readText())
        assertFalse(backup.exists())
    }

    @Test fun scanRecoversInterruptedReplacement() {
        install("one")
        assertTrue(target.renameTo(backup))
        ModelDirectoryCommitter.recover(root)
        assertEquals("one", target.resolve("tokens.txt").readText())
    }

    @Test fun concurrentWritersAndDeletesAreSerialized() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            (1..40).map { n ->
                pool.submit {
                    if (n % 5 == 0) assertTrue(ModelDirectoryCommitter.delete(target) {})
                    else install(n.toString())
                }
            }.forEach { it.get(10, TimeUnit.SECONDS) }
            assertFalse(backup.exists())
            if (target.exists()) assertEquals(
                target.resolve("model.onnx").readText(), target.resolve("tokens.txt").readText()
            )
        } finally {
            pool.shutdownNow()
        }
    }
}
