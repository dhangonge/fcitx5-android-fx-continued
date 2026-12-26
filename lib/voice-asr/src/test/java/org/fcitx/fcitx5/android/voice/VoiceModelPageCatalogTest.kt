/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.voice

import org.fcitx.fcitx5.android.voice.engine.ModelFile
import org.fcitx.fcitx5.android.voice.engine.ModelKind
import org.fcitx.fcitx5.android.voice.engine.RemoteModel
import org.junit.Assert.*
import org.junit.Test

class VoiceModelPageCatalogTest {
    private val streaming = RemoteModel("stream", "简短流式名称", 200L, "https://example.com/a", ModelKind.STREAMING,
        "mirror/model", listOf(ModelFile("weights", 100L)))
    private val batch = RemoteModel("batch", "整句名称", 300L, "https://example.com/b", ModelKind.BATCH)

    @Test
    fun removesInstalledAndDuplicateEntries() {
        assertEquals(listOf(batch), VoiceModelPageCatalog.downloadable(listOf(streaming, batch, batch), setOf("stream"), null))
    }

    @Test
    fun filtersByEngineWithoutChangingSelection() {
        assertEquals(listOf(streaming), VoiceModelPageCatalog.downloadable(listOf(streaming, batch), emptySet(), ModelKind.STREAMING))
        assertEquals(listOf(batch), VoiceModelPageCatalog.downloadable(listOf(streaming, batch), emptySet(), ModelKind.BATCH))
    }

    @Test
    fun showsCatalogLabelsAndKeepsUnknownImportNames() {
        assertEquals("简短流式名称", VoiceModelPageCatalog.label(listOf(streaming), "stream"))
        assertEquals("custom-import", VoiceModelPageCatalog.label(listOf(streaming), "custom-import"))
    }

    @Test
    fun sourceAndDisplayedSizeMatchTheActualDownload() {
        assertTrue(VoiceModelPageCatalog.usesMirror(streaming, false))
        assertEquals(100L, VoiceModelPageCatalog.downloadBytes(streaming, false))
        assertFalse(VoiceModelPageCatalog.usesMirror(streaming, true))
        assertEquals(200L, VoiceModelPageCatalog.downloadBytes(streaming, true))
        assertFalse(VoiceModelPageCatalog.usesMirror(batch, false))
        assertEquals(300L, VoiceModelPageCatalog.downloadBytes(batch, false))
    }
}
