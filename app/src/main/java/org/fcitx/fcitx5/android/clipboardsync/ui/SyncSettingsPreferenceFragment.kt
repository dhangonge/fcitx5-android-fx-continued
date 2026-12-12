/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.os.Bundle
import android.view.View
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

    override fun onDestroyView() {
        highlighter?.close()
        highlighter = null
        decoration?.close()
        decoration = null
        super.onDestroyView()
    }
}
