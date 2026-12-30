/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Intent
import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceVisibilityEvaluator
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog
import org.fcitx.fcitx5.android.ui.main.settings.icon.IconThemeListActivity
import org.fcitx.fcitx5.android.utils.navigateWithAnim

/** Keeps the old keyboard tools' dialogs, file handling and lifecycle in one implementation. */
class SettingsSectionFragment : KeyboardGroupFragment() {
    private val section: String get() = requireArguments().getString("section")!!
    override val selectedKeys: Set<String> get() = SettingsCatalog.items
        .filter { it.section == section && it.provider == "keyboard" }.map { it.key }.toSet()
    override val selectedTools: Set<String> get() = SettingsCatalog.actions
        .filter { it.section == section && it.kind == SettingsCatalog.Kind.TOOL }.map { it.key }.toSet()
    override fun getPageTitle() = getString(SettingsCatalog.sectionTitle(section))
    private var advancedEvaluator: ManagedPreferenceVisibilityEvaluator? = null

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        super.onPreferenceUiCreated(screen)
        advancedEvaluator?.destroy()
        advancedEvaluator = null
        val advanced = AppPrefs.getInstance().advanced
        val keys = SettingsCatalog.items.filter { it.section == section && it.provider == "advanced" }.map { it.key }.toSet()
        if (keys.isNotEmpty()) {
            advanced.managedPreferencesUi.filter { it.key in keys }.forEach { ui ->
                screen.addPreference(ui.createUi(requireContext()).apply {
                    isEnabled = ui.isEnabled()
                    if (key == "keyboard_height_percent_base") setTitle(R.string.settings_height_calculation)
                })
            }
            advancedEvaluator = ManagedPreferenceVisibilityEvaluator(advanced) { changes ->
                activity?.runOnUiThread {
                    changes.forEach { (key, enabled) -> findPreference<Preference>(key)?.isEnabled = enabled }
                }
            }.also { it.evaluateVisibility() }
        }
        if (section == "icons") {
            screen.addPreference(Preference(requireContext()).apply {
                key = "action_icon_theme"
                isPersistent = false
                isIconSpaceReserved = false
                setTitle(R.string.icon_theme)
                setOnPreferenceClickListener {
                    startActivity(Intent(requireContext(), IconThemeListActivity::class.java))
                    true
                }
                order = -1
            })
        }
        if (section == "advanced") {
            screen.addPreference(Preference(requireContext()).apply {
                key = "action_global_options"
                isPersistent = false
                isIconSpaceReserved = false
                setTitle(R.string.global_options)
                order = -1
                setOnPreferenceClickListener { navigateWithAnim(SettingsRoute.GlobalConfig); true }
            })
        }
        if (section == "layout") {
            // Reparent existing rows after legacy flat-list filtering and tool creation.
            val rows = (0 until screen.preferenceCount).map(screen::getPreference)
            screen.removeAll()
            fun group(title: Int, items: List<Preference>) {
                val category = PreferenceCategory(requireContext()).apply { setTitle(title); isIconSpaceReserved = false }
                screen.addPreference(category)
                items.forEach { category.addPreference(it.apply { order = Preference.DEFAULT_ORDER }) }
            }
            val layoutTools = setOf("tool_try_saved_keyboard", "tool_text_layout_editor", "text_keyboard_layout_file_select", "tool_numeric_layout_override", "tool_web_editor_bridge")
            group(R.string.settings_layout_size, rows.filter { it.key !in layoutTools })
            group(R.string.settings_layout_tools, rows.filter { it.key in layoutTools })
        }
    }

    override fun onDestroy() {
        advancedEvaluator?.destroy()
        advancedEvaluator = null
        super.onDestroy()
    }
}
