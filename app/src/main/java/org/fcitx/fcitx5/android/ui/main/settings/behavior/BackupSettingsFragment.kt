/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import androidx.preference.PreferenceScreen

/** Reuses the original data save, document launchers, confirmation and import flow. */
class BackupSettingsFragment : AdvancedSettingsFragment() {
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        screen.removeAll()
        super.onPreferenceUiCreated(screen)
    }
}
