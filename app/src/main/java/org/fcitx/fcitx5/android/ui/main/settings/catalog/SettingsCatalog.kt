/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.catalog

import org.fcitx.fcitx5.android.R

/** Static metadata only: no preference values, plugin names or core initialization. */
object SettingsCatalog {
    data class Home(val id: String, val group: String, val title: Int, val summary: Int, val icon: Int, val target: SettingsTarget)
    data class Item(val key: String, val title: Int, val provider: String, val section: String, val target: SettingsTarget, val secondaryKeys: List<String> = emptyList())
    enum class Kind { TOOL, DATA, SYNC, DEVELOPER, ABOUT, CORE }
    data class Action(val key: String, val title: Int, val section: String, val target: SettingsTarget, val kind: Kind, val dangerous: Boolean = false)

    val groupTitles = linkedMapOf(
        "input" to R.string.settings_group_input,
        "appearance" to R.string.settings_group_appearance,
        "tools" to R.string.settings_group_tools,
        "system" to R.string.settings_group_system
    )
    val home = listOf(
        Home("input", "input", R.string.settings_entry_input, R.string.settings_summary_input, R.drawable.ic_baseline_language_24, SettingsTarget.Route("input")),
        Home("layout", "input", R.string.settings_entry_layout, R.string.settings_summary_layout, R.drawable.ic_baseline_keyboard_24, SettingsTarget.Section("layout")),
        Home("keys", "input", R.string.settings_entry_keys, R.string.settings_summary_keys, R.drawable.ic_baseline_keyboard_24, SettingsTarget.Section("keys")),
        Home("candidates", "input", R.string.settings_entry_candidates, R.string.settings_summary_candidates, R.drawable.ic_baseline_list_alt_24, SettingsTarget.Route("candidates")),
        Home("voice", "input", R.string.settings_entry_voice, R.string.settings_summary_voice, R.drawable.ic_baseline_keyboard_voice_24, SettingsTarget.Section("voice")),
        Home("theme", "appearance", R.string.settings_entry_theme, R.string.settings_summary_theme, R.drawable.ic_baseline_palette_24, SettingsTarget.Route("theme")),
        Home("icons", "appearance", R.string.settings_entry_icons, R.string.settings_summary_icons, R.drawable.ic_baseline_text_format_24, SettingsTarget.Section("icons")),
        Home("feedback", "appearance", R.string.settings_entry_feedback, R.string.settings_summary_feedback, R.drawable.ic_baseline_tune_24, SettingsTarget.Section("feedback")),
        Home("toolbar", "appearance", R.string.settings_entry_toolbar, R.string.settings_summary_toolbar, R.drawable.ic_baseline_tune_24, SettingsTarget.Section("toolbar")),
        Home("clipboard", "tools", R.string.settings_entry_clipboard, R.string.settings_summary_clipboard, R.drawable.ic_baseline_content_paste_24, SettingsTarget.Route("clipboard")),
        Home("symbols", "tools", R.string.settings_entry_symbols, R.string.settings_summary_symbols, R.drawable.ic_baseline_emoji_symbols_24, SettingsTarget.Route("symbols")),
        Home("backup", "tools", R.string.settings_entry_backup, R.string.settings_summary_backup, R.drawable.ic_baseline_settings_backup_restore_24, SettingsTarget.Route("backup")),
        Home("addons", "system", R.string.settings_entry_addons, R.string.settings_summary_addons, R.drawable.ic_baseline_extension_24, SettingsTarget.Route("addons")),
        Home("plugins", "system", R.string.settings_entry_plugins, R.string.settings_summary_plugins, R.drawable.ic_baseline_android_24, SettingsTarget.Route("plugins")),
        Home("advanced", "system", R.string.settings_entry_advanced, R.string.settings_summary_advanced, R.drawable.ic_baseline_settings_24, SettingsTarget.Section("advanced")),
        Home("about", "system", R.string.settings_entry_about, R.string.settings_summary_about, R.drawable.ic_baseline_info_24, SettingsTarget.Route("about")),
    )
    val items = listOf(
        Item("keyboard_height_percent", R.string.keyboard_height, "keyboard", "layout", SettingsTarget.Section("layout"), secondaryKeys = listOf("keyboard_height_percent_landscape")),
        Item("keyboard_side_padding", R.string.keyboard_side_padding, "keyboard", "layout", SettingsTarget.Section("layout"), secondaryKeys = listOf("keyboard_side_padding_landscape")),
        Item("keyboard_bottom_padding", R.string.keyboard_bottom_padding, "keyboard", "layout", SettingsTarget.Section("layout"), secondaryKeys = listOf("keyboard_bottom_padding_landscape")),
        Item("expand_keypress_area", R.string.expand_keypress_area, "keyboard", "layout", SettingsTarget.Section("layout")),
        Item("split_keyboard_enabled", R.string.split_keyboard_enabled, "keyboard", "layout", SettingsTarget.Section("layout")),
        Item("split_keyboard_use_landscape_layout", R.string.split_keyboard_use_landscape_layout, "keyboard", "layout", SettingsTarget.Section("layout")),
        Item("popup_on_key_press", R.string.popup_on_key_press, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("keyboard_long_press_delay", R.string.keyboard_long_press_delay, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("swipe_symbol_behavior", R.string.swipe_symbol_behavior, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("keep_keyboard_letters_uppercase", R.string.keep_keyboard_letters_uppercase, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("reset_keyboard_on_focus_change", R.string.reset_keyboard_on_focus_change, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("space_long_press_behavior", R.string.space_long_press_behavior, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("space_key_label_mode", R.string.space_key_label_mode, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("space_swipe_move_cursor", R.string.space_swipe_move_cursor, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("show_lang_switch_key", R.string.show_lang_switch_key, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("lang_switch_key_behavior", R.string.lang_switch_key_behavior, "keyboard", "keys", SettingsTarget.Section("keys")),
        Item("haptic_on_keypress", R.string.button_haptic_feedback, "keyboard", "feedback", SettingsTarget.Section("feedback")),
        Item("haptic_on_keyup", R.string.button_up_haptic_feedback, "keyboard", "feedback", SettingsTarget.Section("feedback")),
        Item("haptic_on_repeat", R.string.haptic_on_repeat, "keyboard", "feedback", SettingsTarget.Section("feedback")),
        Item("button_vibration_press_milliseconds", R.string.button_vibration_milliseconds, "keyboard", "feedback", SettingsTarget.Section("feedback"), secondaryKeys = listOf("button_vibration_long_press_milliseconds")),
        Item("button_vibration_press_amplitude", R.string.button_vibration_amplitude, "keyboard", "feedback", SettingsTarget.Section("feedback"), secondaryKeys = listOf("button_vibration_long_press_amplitude")),
        Item("sound_on_keypress", R.string.button_sound, "keyboard", "feedback", SettingsTarget.Section("feedback")),
        Item("button_sound_volume", R.string.button_sound_volume, "keyboard", "feedback", SettingsTarget.Section("feedback")),
        Item("expand_toolbar_by_default", R.string.expand_toolbar_by_default, "keyboard", "toolbar", SettingsTarget.Section("toolbar")),
        Item("toolbar_manually_toggled", R.string.toolbar_manually_toggled, "keyboard", "toolbar", SettingsTarget.Section("toolbar")),
        Item("inline_suggestions", R.string.inline_suggestions, "keyboard", "toolbar", SettingsTarget.Section("toolbar")),
        Item("show_number_row", R.string.show_number_row, "keyboard", "toolbar", SettingsTarget.Section("toolbar")),
        Item("toolbar_num_row_on_password", R.string.toolbar_num_row_on_password, "keyboard", "toolbar", SettingsTarget.Section("toolbar")),
        Item("horizontal_candidate_style", R.string.horizontal_candidate_style, "keyboard", "candidates", SettingsTarget.Route("candidates")),
        Item("expanded_candidate_style", R.string.expanded_candidate_style, "keyboard", "candidates", SettingsTarget.Route("candidates")),
        Item("expanded_candidate_grid_span_count_portrait", R.string.expanded_candidate_grid_span_count, "keyboard", "candidates", SettingsTarget.Route("candidates"), secondaryKeys = listOf("expanded_candidate_grid_span_count_landscape")),
        Item("show_voice_input_button", R.string.show_voice_input_button, "keyboard", "voice", SettingsTarget.Section("voice")),
        Item("preferred_voice_input", R.string.preferred_voice_input, "keyboard", "voice", SettingsTarget.Section("voice")),
        Item("show_candidates_window", R.string.show_candidates_window, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("physical_keyboard_horizontal_candidate_bar", R.string.physical_keyboard_horizontal_candidate_bar, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidates_window_orientation", R.string.candidates_orientation, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("virtual_keyboard_candidates_position", R.string.candidates_position, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidates_window_min_width", R.string.candidates_window_min_width, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidates_window_padding", R.string.candidates_window_padding, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidates_window_font_size", R.string.candidates_font_size, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidates_window_radius", R.string.candidates_window_radius, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidate_highlight_radius", R.string.candidate_highlight_radius, "candidates", "window", SettingsTarget.Route("candidates")),
        Item("candidates_item_padding_vertical", R.string.candidates_padding, "candidates", "window", SettingsTarget.Route("candidates"), secondaryKeys = listOf("candidates_item_padding_horizontal")),
        Item("clipboard_enable", R.string.clipboard_listening, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_limit_local", R.string.clipboard_limit_local, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_limit_remote", R.string.clipboard_limit_remote, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_limit_media", R.string.clipboard_limit_media, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_suggestion", R.string.clipboard_suggestion, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_item_timeout", R.string.clipboard_suggestion_timeout, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_return_after_paste", R.string.clipboard_return_after_paste, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("clipboard_mask_sensitive", R.string.clipboard_mask_sensitive, "clipboard", "clipboard", SettingsTarget.Route("clipboard")),
        Item("hide_unsupported_emojis", R.string.hide_unsupported_emojis, "symbols", "symbols", SettingsTarget.Route("symbols")),
        Item("default_emoji_skin_tone", R.string.default_emoji_skin_tone, "symbols", "symbols", SettingsTarget.Route("symbols")),
        Item("key_border", R.string.key_border, "theme", "theme", SettingsTarget.Route("theme")),
        Item("key_border_stroke", R.string.key_border_stroke, "theme", "theme", SettingsTarget.Route("theme")),
        Item("special_key_oval_shape", R.string.special_key_oval_shape, "theme", "theme", SettingsTarget.Route("theme")),
        Item("key_ripple_effect", R.string.key_ripple_effect, "theme", "theme", SettingsTarget.Route("theme")),
        Item("key_horizontal_margin", R.string.key_horizontal_margin, "theme", "theme", SettingsTarget.Route("theme"), secondaryKeys = listOf("key_horizontal_margin_landscape")),
        Item("key_vertical_margin", R.string.key_vertical_margin, "theme", "theme", SettingsTarget.Route("theme"), secondaryKeys = listOf("key_vertical_margin_landscape")),
        Item("key_radius", R.string.key_radius, "theme", "theme", SettingsTarget.Route("theme")),
        Item("text_editing_button_radius", R.string.text_editing_button_radius, "theme", "theme", SettingsTarget.Route("theme")),
        Item("clipboard_entry_radius", R.string.clipboard_entry_radius, "theme", "theme", SettingsTarget.Route("theme")),
        Item("punctuation_position", R.string.punctuation_position, "theme", "theme", SettingsTarget.Route("theme")),
        Item("navbar_background", R.string.navbar_background, "theme", "theme", SettingsTarget.Route("theme")),
        Item("follow_system_dark_mode", R.string.follow_system_day_night_theme, "theme", "theme", SettingsTarget.Route("theme")),
        Item("light_mode_theme", R.string.light_mode_theme, "theme", "theme", SettingsTarget.Route("theme")),
        Item("dark_mode_theme", R.string.dark_mode_theme, "theme", "theme", SettingsTarget.Route("theme")),
        Item("ignore_system_cursor", R.string.ignore_sys_cursor, "advanced", "advanced", SettingsTarget.Section("advanced")),
        Item("hide_key_config", R.string.hide_key_config, "advanced", "advanced", SettingsTarget.Section("advanced")),
        Item("disable_animation", R.string.disable_animation, "advanced", "advanced", SettingsTarget.Section("advanced")),
        Item("vivo_keypress_workaround", R.string.vivo_keypress_workaround, "advanced", "advanced", SettingsTarget.Section("advanced")),
        Item("ignore_system_window_insets", R.string.ignore_system_window_insets, "advanced", "advanced", SettingsTarget.Section("advanced")),
        Item("allow_original_plugins", R.string.allow_original_plugins, "advanced", "plugins", SettingsTarget.Route("plugins")),
        Item("allowed_plugin_prefixes", R.string.allowed_plugin_prefixes, "advanced", "plugins", SettingsTarget.Route("plugins")),
        Item("keyboard_height_percent_base", R.string.settings_height_calculation, "advanced", "layout", SettingsTarget.Section("layout")),
    )
    val actions = listOf(
        Action("split_keyboard_calibration", R.string.split_keyboard_calibration_title, "layout", SettingsTarget.Section("layout"), Kind.TOOL, false),
        Action("tool_edit_buttons", R.string.edit_buttons, "toolbar", SettingsTarget.Section("toolbar"), Kind.TOOL, false),
        Action("tool_voice_models", R.string.voice_model_manage_title, "voice", SettingsTarget.Section("voice"), Kind.TOOL, false),
        Action("tool_fontset_editor", R.string.edit_fontset, "icons", SettingsTarget.Section("icons"), Kind.TOOL, false),
        Action("tool_popup_editor", R.string.edit_popup_preset, "keys", SettingsTarget.Section("keys"), Kind.TOOL, false),
        Action("tool_text_layout_editor", R.string.edit_text_keyboard_layout, "layout", SettingsTarget.Section("layout"), Kind.TOOL, false),
        Action("text_keyboard_layout_file_select", R.string.text_keyboard_layout_file_select_title, "layout", SettingsTarget.Section("layout"), Kind.TOOL, false),
        Action("tool_numeric_layout_override", R.string.numeric_layout_override_title, "layout", SettingsTarget.Section("layout"), Kind.TOOL, false),
        Action("tool_web_editor_bridge", R.string.web_editor_bridge_title, "layout", SettingsTarget.Section("layout"), Kind.TOOL, true),
        Action("action_browse_user_data", R.string.browse_user_data_dir, "backup", SettingsTarget.Route("backup"), Kind.DATA, true),
        Action("action_export_user_data", R.string.export_user_data, "backup", SettingsTarget.Route("backup"), Kind.DATA, true),
        Action("action_import_user_data", R.string.import_user_data, "backup", SettingsTarget.Route("backup"), Kind.DATA, true),
        Action("clipboard_sync_settings_entry", R.string.clipboard_sync_settings, "clipboard", SettingsTarget.Route("clipboard"), Kind.SYNC),
        Action("action_real_time_logs", R.string.real_time_logs, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, false),
        Action("verbose_log", R.string.verbose_log, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, false),
        Action("editor_info_inspector", R.string.editor_info_inspector, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, false),
        Action("action_restart_fcitx", R.string.restart_fcitx_instance, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, true),
        Action("action_rebuild_data", R.string.delete_and_sync_data, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, true),
        Action("action_clear_clipboard", R.string.clear_clb_db, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, true),
        Action("action_heap_dump", R.string.capture_heap_dump, "developer", SettingsTarget.Route("developer"), Kind.DEVELOPER, true),
        Action("action_check_update", R.string.settings_check_update, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("action_faq", R.string.faq, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("action_privacy", R.string.privacy_policy, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("action_open_source", R.string.open_source_licenses, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("action_source", R.string.source_code, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("action_license", R.string.license, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("about_current_version", R.string.current_version, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("about_git_hash", R.string.build_git_hash, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("about_build_time", R.string.build_time, "about", SettingsTarget.Route("about"), Kind.ABOUT),
        Action("action_global_options", R.string.global_options, "advanced", SettingsTarget.Route("global"), Kind.CORE),
    )
    fun sectionTitle(section: String): Int = when (section) {
        "window" -> R.string.settings_candidates_window
        "developer" -> R.string.developer
        else -> home.first { it.id == section }.title
    }
}
