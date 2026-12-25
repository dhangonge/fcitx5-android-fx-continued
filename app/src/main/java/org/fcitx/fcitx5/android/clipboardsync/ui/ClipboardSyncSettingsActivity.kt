/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar

class ClipboardSyncSettingsActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_FOCUS_KEY = "focus_key"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsTheme.applyToActivity(this)
        enableEdgeToEdge()
        setContentView(R.layout.activity_clipboard_sync_settings)
        bindSettingsToolbar(findViewById<MaterialToolbar>(R.id.toolbar), findViewById(R.id.settings_container))
        supportActionBar?.title = getString(R.string.settings_title)

        if (savedInstanceState == null) {
            val key = intent.getStringExtra(EXTRA_FOCUS_KEY)
            val filter = key?.startsWith("filter_") == true || key?.startsWith("sync_filter_") == true
            val fragment = if (filter) SettingsActivity.SyncFilterSettingsFragment() else SettingsActivity.SettingsFragment()
            fragment.arguments = Bundle().apply { putString(EXTRA_FOCUS_KEY, key) }
            supportFragmentManager.beginTransaction()
                .replace(R.id.settings_container, fragment)
                .commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
        } else {
            finish()
        }
        return true
    }
}
