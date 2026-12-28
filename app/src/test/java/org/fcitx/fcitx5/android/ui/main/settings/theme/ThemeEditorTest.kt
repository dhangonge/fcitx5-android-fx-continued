/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.MonetThemeMapping
import org.fcitx.fcitx5.android.data.theme.SystemColorResourceId
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeEditorTest {
    @Test
    fun editorScalesOnlyTheKeyboardRows() {
        val portrait = themePreviewScale(1080, 800, 1080, 2000, 120)
        assertEquals(0.75f, portrait, 0.001f)
        assertEquals(720, 120 + (800 * portrait).toInt())
        assertEquals(0.35f, themePreviewScale(2400, 600, 2400, 800, 140), 0.001f)
        assertEquals(portrait, themePreviewScale(1080, 800, 1080, 2000, 120), 0f)
    }

    @Test
    fun splitScreenFitsTheAvailableWidthAndAnUnboundPreviewStaysFullSize() {
        assertEquals(0.5f, themePreviewScale(1080, 800, 540, 2000, 120), 0f)
        assertEquals(1f, themePreviewScale(1080, 800, 0, 0, 120), 0f)
        assertEquals(1f, themePreviewScale(1080, 400, 1080, 2400, 120), 0f)
    }

    @Test
    fun android12And13DarkPaletteDoesNotReuseTheLightMapping() {
        for (sdk in 31..33) {
            val dark = MonetThemeMapping.createDefault(true, sdk)
            val light = MonetThemeMapping.createDefault(false, sdk)
            assertEquals(SystemColorResourceId.SYSTEM_NEUTRAL1_900, dark.keyboardColor)
            assertEquals(SystemColorResourceId.SYSTEM_NEUTRAL1_100, dark.keyTextColor)
            assertEquals(SystemColorResourceId.SYSTEM_NEUTRAL2_1000, dark.barColor)
            assertEquals(SystemColorResourceId.SYSTEM_ACCENT1_200, dark.accentKeyBackgroundColor)
            assertEquals(SystemColorResourceId.SYSTEM_ACCENT1_800, dark.accentKeyTextColor)
            assertEquals(SystemColorResourceId.SYSTEM_NEUTRAL1_50, light.keyboardColor)
            assertEquals(SystemColorResourceId.SYSTEM_NEUTRAL1_900, light.keyTextColor)
        }
    }

    @Test
    fun newerPalettesUseExplicitSurfaceRolesAndMatchingHighlights() {
        val light = MonetThemeMapping.createDefault(false, 34)
        val dark = MonetThemeMapping.createDefault(true, 36)
        assertEquals(SystemColorResourceId.SYSTEM_SURFACE_CONTAINER_HIGHEST_LIGHT, light.barColor)
        assertEquals(SystemColorResourceId.SYSTEM_SURFACE_CONTAINER_HIGH_DARK, dark.barColor)
        for (palette in listOf(dark, light)) {
            assertEquals(palette.keyTextColor, palette.keyPressHighlightColor)
            assertEquals(palette.accentKeyTextColor, palette.genericActiveForegroundColor)
            assertEquals(palette.accentKeyBackgroundColor, palette.genericActiveBackgroundColor)
        }
    }
}
