/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import org.fcitx.fcitx5.android.clipboardsync.ui.StoragePathUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoragePathUtilsTest {
    @Test fun literalFolderNamesAreNotFormEncoded() {
        val folder = "/Download/云同步 + 100%/%2F"
        assertEquals(folder, StoragePathUtils.formatStoragePath(folder))
        assertEquals(folder, StoragePathUtils.formatStoragePath("/storage/emulated/0$folder"))
        assertEquals("/Download/++", StoragePathUtils.formatStoragePath(" Download//++ "))
    }

    @Test fun distinguishExternalVolumesAndClearTheLastLocation() {
        assertEquals("/", StoragePathUtils.formatStoragePath("/storage/emulated/0"))
        val sd = "/storage/AB01-23CD/Download/A+B"
        assertEquals(sd, StoragePathUtils.formatStoragePath(sd))
        assertNull(StoragePathUtils.formatStoragePath(" "))
        assertNull(StoragePathUtils.derivePersistableUri(""))
    }

    @Test fun explicitFileUriKeepsItsSchemeAndEncoding() {
        val file = "file:///storage/emulated/0/Download/图%20片+A"
        assertEquals(file, StoragePathUtils.formatStoragePath(file))
        assertEquals(file, StoragePathUtils.derivePersistableUri(file))
    }
}
