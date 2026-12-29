/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.os.Bundle
import android.view.View
import android.widget.EditText
import androidx.fragment.app.DialogFragment
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsPreferenceDecoration
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsPreferenceHighlighter
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsFocusRequest

abstract class SyncSettingsPreferenceFragment : PreferenceFragmentCompat() {
    private var decoration: SettingsPreferenceDecoration? = null
    private var highlighter: SettingsPreferenceHighlighter? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(null)
        listView.clipToPadding = false
        decoration = SettingsPreferenceDecoration(listView)
        highlighter = SettingsPreferenceHighlighter(listView, decoration!!)
        arguments?.getString(ClipboardSyncSettingsActivity.EXTRA_FOCUS_KEY)?.let {
            highlighter?.focus(SettingsFocusRequest(it))
        }
    }

    protected fun showEditor(editor: DialogFragment) {
        val tag = "sync_preference_dialog"
        val manager = childFragmentManager
        if (!manager.isStateSaved && manager.findFragmentByTag(tag) == null) {
            editor.showNow(manager, tag)
        }
    }

    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (preference !is EditTextPreference) return super.onDisplayPreferenceDialog(preference)
        showEditor(SyncEditTextPreferenceDialogFragment.newInstance(preference.key))
    }

    open fun bindDialogEditText(preference: EditTextPreference, editText: EditText) = Unit

    override fun onDestroyView() {
        highlighter?.close()
        highlighter = null
        decoration?.close()
        decoration = null
        super.onDestroyView()
    }
}
