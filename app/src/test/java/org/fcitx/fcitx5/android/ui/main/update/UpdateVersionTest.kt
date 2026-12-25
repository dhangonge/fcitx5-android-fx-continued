/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {
    private fun version(text: String) = checkNotNull(UpdateVersion.parse(text))

    @Test fun comparesForkCounterAcrossCodenames() {
        val current = version("0.1.3-Vega-2")
        assertTrue(version("0.1.3-Vega-3") > current)
        assertTrue(version("0.1.3-Lyra-3") > current)
        assertEquals(current, version("0.1.3-Lyra-2"))
    }

    @Test fun ignoresDigitsInGitHashes() {
        val first = version("0.1.3-Vega-2-0-g123abc")
        val second = version("0.1.3-Vega-2-0-g456def")
        assertEquals(first, second)
        assertEquals(0, first.compareTo(second))
        assertEquals(version("0.1.3-Vega-2"), first)
    }

    @Test fun nightlyUsesDistanceWithoutDateOrAbi() {
        val expected = "0.1.3-Vega-2-8-gf0a637fb"
        val nightly = version("nightly-$expected-20261212-022000")
        assertTrue(nightly > version("0.1.3-Vega-2"))
        assertEquals(UpdateVersion(0, 1, 3, 2, 8), nightly)
        assertEquals(expected, UpdateVersion.extract("fcitx5-android-$expected-arm64-v8a.apk"))
    }

    @Test fun supportsPlainUpstreamTagsAndHistoricalAssets() {
        assertTrue(version("v0.1.4") > version("0.1.3-Vega-99-888-gfab123"))
        assertEquals(UpdateVersion(0, 1, 2, 0, 352), version("app-0.1.2-352-g6f8634b9.apk"))
        assertNull(UpdateVersion.parse("nightly-20261212-022000"))
    }
}
