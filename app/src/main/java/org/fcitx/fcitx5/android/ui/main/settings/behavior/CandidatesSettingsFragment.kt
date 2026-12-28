/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceVisibilityEvaluator
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.addPreference

class CandidatesSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().candidates) {
    private var keyboardEvaluator: ManagedPreferenceVisibilityEvaluator? = null

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val windowRows = (0 until screen.preferenceCount).map(screen::getPreference)
        screen.removeAll()
        val keyboard = AppPrefs.getInstance().keyboard
        val keys = SettingsCatalog.items.filter { it.section == "candidates" }.map { it.key }.toSet()
        screen.addCategory(R.string.settings_candidates_keyboard) {
            keyboard.managedPreferencesUi.filter { it.key in keys }.forEach { ui ->
                addPreference(ui.createUi(requireContext()).apply { isEnabled = ui.isEnabled() })
            }
            addPreference(getString(R.string.candidate_page_help), getString(R.string.candidate_page_help_summary)) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.candidate_page_help)
                    .setMessage(R.string.candidate_page_help_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }.key = "candidate_page_help"
        }
        screen.addCategory(R.string.settings_candidates_window) {
            windowRows.forEach { addPreference(it) }
        }
        keyboardEvaluator?.destroy()
        keyboardEvaluator = ManagedPreferenceVisibilityEvaluator(keyboard) { changes ->
            activity?.runOnUiThread {
                changes.forEach { (key, enabled) -> findPreference<Preference>(key)?.isEnabled = enabled }
            }
        }.also { it.evaluateVisibility() }
    }

    override fun onDestroy() {
        keyboardEvaluator?.destroy()
        keyboardEvaluator = null
        super.onDestroy()
    }
}
