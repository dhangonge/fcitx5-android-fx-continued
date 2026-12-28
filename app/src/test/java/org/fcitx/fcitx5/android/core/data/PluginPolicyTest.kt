/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPolicyTest {
    private val official = "org.fcitx.fcitx5.android.plugin.clipboard_filter"
    private val additional = setOf("  com.example.plugins. ", "", " . ")

    @Test
    fun signingIsRequiredByDefaultIncludingTheOriginalPackageName() {
        assertTrue(PluginPolicy.allows(official, true, false, emptySet()))
        assertFalse(PluginPolicy.allows(official, false, false, additional))
        assertFalse(PluginPolicy.allows("com.example.plugins.ime", false, false, additional))
    }

    @Test
    fun optInRequiresAnExactPackageOrADotBoundary() {
        for (pkg in listOf(official, "$official.debug", "com.example.plugins", "com.example.plugins.ime")) {
            assertTrue(pkg, PluginPolicy.allows(pkg, false, true, additional))
        }
        for (pkg in listOf("org.fcitx.fcitx5.androidx", "com.example.plugins2", "com.example", "x")) {
            assertFalse(pkg, PluginPolicy.allows(pkg, false, true, additional))
        }
    }
}
