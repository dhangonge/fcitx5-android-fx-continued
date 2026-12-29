/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import org.junit.Assert.*
import org.junit.Test

class ScreenshotPolicyTest {
    private val now = 1_800_000_000_000L
    private val second = now / 1000L
    private val policy = ScreenshotPolicy(now - 200_000, null, emptySet())

    private fun accepts(
        name: String = "Screenshot_20261229-083001.png",
        path: String = "Pictures/Screenshots/",
        bucket: String = "Screenshots",
        id: Long = 1,
        added: Long = second - 1,
        taken: Long = now - 1200,
        source: ScreenshotPolicy = policy
    ) = source.accept(id, name, bucket, path, added, taken, now)

    @Test fun supportsAndroidAndOemScreenshotNamesAndPreQAlbums() {
        assertTrue(accepts())
        assertTrue(accepts("截屏_2026-12-29.png", "DCIM/截屏/"))
        assertTrue(accepts("螢幕截圖 2026-12-29.png", "Pictures/螢幕截圖/"))
        assertTrue(accepts("Screenshot-1.jpg", "DCIM/Screenshots/"))
        assertTrue(accepts("Screen_Shot_1.webp", "Pictures/", taken = 0))
        assertTrue(accepts("screen-shot.1.png", "", bucket = "Screen Shots"))
    }

    @Test fun screenshotsInChatsDownloadsOrBackupFoldersAreNotLocalCaptures() {
        for (path in listOf(
            "Download/", "Download/Screenshots/", "DCIM/Camera/", "Pictures/Screenshots Backup/",
            "Pictures/Chat/", "Pictures/Screenshots/shared/", "Pictures/MyScreenshots/"
        )) {
            assertFalse(path, accepts(path = path))
        }
        assertFalse(accepts(path = "", bucket = "Camera"))
        assertFalse(accepts(path = "", bucket = ""))
        assertFalse(accepts("IMG_003.png"))
        assertFalse(accepts("IMG_截图_001.png", "DCIM/"))
        assertFalse(accepts("ScreenshotNotes_1.png"))
    }

    @Test fun skipTheConfiguredSyncDirectoryEvenIfItIsAScreenshotAlbum() {
        val downloads = ScreenshotPolicy(now - 20_000, "/Pictures/Screenshots", emptySet())
        assertFalse(accepts(source = downloads))
        assertFalse(accepts(path = "", source = downloads))
        assertTrue(accepts(path = "DCIM/Screenshots/", source = downloads))
        val sd = ScreenshotPolicy(now - 20_000, "/storage/1234-5678/Pictures/Screenshots", emptySet())
        assertFalse(accepts(source = sd))
    }

    @Test fun oldEditsReimportsAndPreSwitchCapturesAreNotNewScreenshots() {
        assertFalse(accepts(added = second - 500))
        assertFalse(accepts(taken = now - 500_000))
        assertFalse(accepts(added = second + 10))
        assertFalse(accepts(taken = now + 1))
        val newAccount = ScreenshotPolicy(now - 500L, null, emptySet())
        assertFalse(accepts(added = second, source = newAccount))
        assertFalse(accepts(added = second - 1, taken = 0L, source = newAccount))
        assertTrue(accepts(added = second, taken = now - 200, source = newAccount))
    }

    @Test fun twoCapturesInTheSameSecondAreDistinctAndRenamingDoesNotRepeatAnUpload() {
        assertTrue(accepts(id = 1))
        policy.markHandled(1L, second - 1)
        assertTrue(accepts(id = 2))
        val saved = policy.markHandled(2L, second - 1)
        assertEquals(2, saved.size)
        val restarted = ScreenshotPolicy(now - 5_000, null, saved)
        assertFalse(accepts("Screenshot_renamed.png", id = 1, source = restarted))
        assertFalse(accepts(id = 2, source = restarted))
        assertTrue(accepts(id = 3, source = restarted))
    }

    @Test fun migratesOldKeysWithoutPersistingFilenames() {
        val old = setOf("1|Screenshot_screen|1.png|${second - 1}")
        val upgraded = ScreenshotPolicy(now - 5_000, null, old)
        assertFalse(accepts("Screenshot_renamed.png", source = upgraded))
        val saved = upgraded.markHandled(2L, second - 1)
        assertEquals(setOf("1|${second - 1}", "2|${second - 1}"), saved)
    }
}
