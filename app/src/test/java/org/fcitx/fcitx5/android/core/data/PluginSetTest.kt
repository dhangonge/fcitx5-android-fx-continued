/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core.data

import org.fcitx.fcitx5.android.core.data.DataManager.PluginPackage
import org.fcitx.fcitx5.android.core.data.DataManager.PluginSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSetTest {
    private val voice = PluginPackage("plugin.voice", "1", 10, "/lib/voice")
    private val extra = PluginPackage("plugin.extra", "1", 20, "/lib/extra")
    private fun PluginPackage.descriptor() =
        PluginDescriptor(packageName, "0.1", null, "description", false, versionName, nativeLibraryDir)

    @Test
    fun descriptionsUseThePluginLocaleOrItsAppLabelForOlderShrunkPackages() {
        val strings = mapOf("description" to "语音识别引擎", "app_name" to "语音引擎")
        fun resolve(key: String, values: Map<String, String>) =
            PluginDescriptor.resolveDescription(key, voice.packageName, values::get)
        assertEquals("语音识别引擎", resolve("@string/description", strings))
        assertEquals("语音引擎", resolve("@string/description", strings - "description"))
        assertEquals("语音引擎", resolve("@string/description", strings + ("description" to " ")))
        assertEquals(voice.packageName, resolve("@string/description", emptyMap()))
        assertEquals("Offline engine", resolve("Offline engine", strings))
    }

    @Test
    fun unchangedRejectedPluginsNeverRequestAnotherReload() {
        val descriptor = extra.descriptor()
        val failures = listOf(
            PluginLoadFailed.InvalidClipboardRules,
            PluginLoadFailed.MissingPluginDescriptor,
            PluginLoadFailed.PluginDescriptorParseError,
            PluginLoadFailed.PluginAPIIncompatible("0.0"),
            PluginLoadFailed.MissingDataDescriptor(descriptor),
            PluginLoadFailed.DataDescriptorParseError(descriptor),
            PluginLoadFailed.PathConflict(descriptor, "usr/dict", FileSource.Main)
        )
        for (reason in failures) {
            val synced = PluginSet(
                setOf(voice, extra), setOf(voice.descriptor()), mapOf(extra.packageName to reason)
            )
            assertFalse(synced.needsReload(setOf(extra, voice)))
            assertTrue(synced.needsReload(setOf(voice)))
            assertTrue(synced.needsReload(setOf(voice, extra.copy(lastUpdateTime = 21))))
        }
    }

    @Test
    fun reloadTracksPackageChangesAndClearsAfterSync() {
        val current = PluginSet(setOf(voice), setOf(voice.descriptor()), emptyMap())
        assertFalse(current.needsReload(setOf(voice)))
        assertTrue(current.needsReload(emptySet()))
        assertTrue(current.needsReload(setOf(voice, extra)))
        assertTrue(current.needsReload(setOf(voice.copy(nativeLibraryDir = "/lib/new"))))
        val update = voice.copy(versionName = "2")
        assertTrue(current.needsReload(setOf(update)))
        val reloaded = PluginSet(setOf(update), setOf(update.descriptor()), emptyMap())
        assertFalse(reloaded.needsReload(setOf(update)))
    }

    @Test
    fun conflictDoesNotLeaveFilesThatPreventOtherPluginsFromLoading() {
        val hierarchy = DataHierarchy()
        hierarchy.install(DataDescriptor("main", mapOf("dict" to "a")), FileSource.Main)
        val bad = DataDescriptor("bad", mapOf("other" to "b"), mapOf("dict" to "other"))
        assertThrows(DataHierarchy.SymlinkConflict::class.java) {
            hierarchy.install(bad, FileSource.Plugin(extra.descriptor()))
        }
        hierarchy.install(DataDescriptor("ok", mapOf("other" to "c")), FileSource.Plugin(voice.descriptor()))
    }
}
