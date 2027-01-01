/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog.Kind
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsTarget
import org.junit.Assert.*
import org.junit.Test

class SettingsCatalogTest {
    @Test fun allManagedKeysHaveExactlyOneDestination() {
        val expected = """
            keyboard_height_percent keyboard_side_padding keyboard_bottom_padding expand_keypress_area
            split_keyboard_enabled split_keyboard_use_landscape_layout popup_on_key_press keyboard_long_press_delay
            swipe_symbol_behavior keep_keyboard_letters_uppercase reset_keyboard_on_focus_change space_long_press_behavior
            space_key_label_mode pinyin_touch_correction space_swipe_move_cursor show_lang_switch_key lang_switch_key_behavior
            haptic_on_keypress haptic_on_keyup haptic_on_repeat button_vibration_press_milliseconds
            button_vibration_press_amplitude sound_on_keypress button_sound_volume expand_toolbar_by_default
            toolbar_manually_toggled inline_suggestions show_number_row toolbar_num_row_on_password horizontal_candidate_style highlight_first_candidate swipe_candidate_pages
            expanded_candidate_style expanded_candidate_grid_span_count_portrait show_voice_input_button preferred_voice_input
            show_candidates_window physical_keyboard_horizontal_candidate_bar candidates_window_orientation
            virtual_keyboard_candidates_position candidates_window_min_width candidates_window_padding candidates_window_font_size
            candidates_window_radius candidate_highlight_radius candidates_item_padding_vertical
            clipboard_enable clipboard_capture_screenshots clipboard_limit_local clipboard_limit_remote clipboard_limit_media clipboard_suggestion
            clipboard_item_timeout clipboard_return_after_paste clipboard_keep_order clipboard_mask_sensitive hide_unsupported_emojis default_emoji_skin_tone
            key_border key_border_stroke special_key_oval_shape key_ripple_effect key_horizontal_margin key_vertical_margin
            key_radius text_editing_button_radius clipboard_entry_radius punctuation_position navbar_background
            follow_system_dark_mode light_mode_theme dark_mode_theme ignore_system_cursor hide_key_config disable_animation
            vivo_keypress_workaround ignore_system_window_insets allow_original_plugins allowed_plugin_prefixes keyboard_height_percent_base
        """.trimIndent().split(Regex("\\s+")).toSet()
        assertEquals(80, expected.size)
        assertEquals(expected, SettingsCatalog.items.map { it.key }.toSet())
        assertEquals(80, SettingsCatalog.items.size)
        assertEquals(mapOf("keyboard" to 36, "candidates" to 10, "clipboard" to 10, "symbols" to 2, "theme" to 14, "advanced" to 8), SettingsCatalog.items.groupingBy { it.provider }.eachCount())
    }

    @Test fun secondaryStorageKeysResolveToTheirVisiblePrimaryRow() {
        val secondary = SettingsCatalog.items.flatMap { it.secondaryKeys }
        assertEquals(setOf("keyboard_height_percent_landscape", "keyboard_side_padding_landscape", "keyboard_bottom_padding_landscape", "button_vibration_long_press_milliseconds", "button_vibration_long_press_amplitude", "expanded_candidate_grid_span_count_landscape", "candidates_item_padding_horizontal", "key_horizontal_margin_landscape", "key_vertical_margin_landscape"), secondary.toSet())
        assertEquals(9, secondary.size)
        assertTrue(secondary.none { key -> SettingsCatalog.items.any { it.key == key } })
    }

    @Test fun staticActionsAndHomeAreCompleteAndUnique() {
        assertEquals(16, SettingsCatalog.home.size)
        assertEquals(4, SettingsCatalog.home.map { it.group }.toSet().size)
        assertEquals(mapOf(Kind.TOOL to 11, Kind.DATA to 3, Kind.SYNC to 1, Kind.DEVELOPER to 7, Kind.ABOUT to 9, Kind.CORE to 2), SettingsCatalog.actions.groupingBy { it.kind }.eachCount())
        val trial = SettingsCatalog.actions.single { it.key == "tool_try_saved_keyboard" }
        assertEquals(SettingsTarget.Section("layout"), trial.target)
        assertEquals(Kind.TOOL, trial.kind)
        val keys = SettingsCatalog.items.map { it.key } + SettingsCatalog.actions.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        val supported = setOf("input", "addons", "theme", "candidates", "clipboard", "symbols", "plugins", "backup", "about", "developer", "global")
        (SettingsCatalog.items.map { it.target } + SettingsCatalog.actions.map { it.target } + SettingsCatalog.home.map { it.target }).forEach { target ->
            when (target) {
                is SettingsTarget.Route -> assertTrue(target.id in supported)
                is SettingsTarget.Section -> assertTrue(target.id in setOf("layout", "keys", "voice", "icons", "feedback", "toolbar", "advanced"))
                is SettingsTarget.Activity -> assertEquals(SettingsTarget.ActivityId.ICON_THEME, target.id)
            }
        }
    }
}
