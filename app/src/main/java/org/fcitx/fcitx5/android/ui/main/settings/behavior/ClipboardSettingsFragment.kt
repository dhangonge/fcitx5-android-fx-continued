/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Intent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.ScreenshotClipboardWatcher
import org.fcitx.fcitx5.android.clipboardsync.ui.ClipboardSyncSettingsActivity
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment

class ClipboardSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().clipboard) {

    private val captureScreenshots = AppPrefs.getInstance().clipboard.captureScreenshots
    private val imagePermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = ScreenshotClipboardWatcher.hasImageReadPermission(requireContext())
        captureScreenshots.setValue(granted)
        findPreference<SwitchPreferenceCompat>(captureScreenshots.key)?.isChecked = granted
        if (!granted) {
            Toast.makeText(requireContext(), R.string.clipboard_capture_screenshots_permission, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val context = requireContext()
        screen.findPreference<Preference>(captureScreenshots.key)?.setOnPreferenceChangeListener { _, newValue ->
            if (newValue == true && !ScreenshotClipboardWatcher.hasImageReadPermission(context)) {
                imagePermission.launch(ScreenshotClipboardWatcher.imageReadPermissions())
                false
            } else {
                true
            }
        }
        screen.addPreference(
            Preference(context).apply {
                key = "clipboard_sync_settings_entry"
                isPersistent = false
                title = context.getString(R.string.clipboard_sync_settings)
                summary = context.getString(R.string.clipboard_sync_settings_summary)
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    startActivity(Intent(context, ClipboardSyncSettingsActivity::class.java))
                    true
                }
            }
        )
    }

    override fun onResume() {
        super.onResume()
        if (captureScreenshots.getValue() && !ScreenshotClipboardWatcher.hasImageReadPermission(requireContext())) {
            captureScreenshots.setValue(false)
            findPreference<SwitchPreferenceCompat>(captureScreenshots.key)?.isChecked = false
        }
    }
}
