/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.app.Dialog
import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.SyncFilterPrefs
import org.fcitx.fcitx5.android.clipboardsync.SyncTarget
import splitties.dimensions.dp

internal enum class SyncProfile(val key: String, val label: Int) {
    OneClip("oneclip", R.string.server_profile_oneclip),
    ClipCascade("clipcascade", R.string.server_profile_clipcascade),
    SyncClipboard("syncclipboard", R.string.server_profile_syncclipboard),
    Custom("custom", R.string.server_profile_custom);

    companion object {
        fun selected(prefs: SharedPreferences): SyncProfile {
            val key = prefs.getString("server_profile_type", null)
            return entries.firstOrNull { it.key == key } ?: SyncClipboard
        }
    }
}

private val DialogFragment.prefs: SharedPreferences
    get() = PreferenceManager.getDefaultSharedPreferences(requireContext())

private val DialogFragment.settings: SettingsActivity.SettingsFragment
    get() = requireParentFragment() as SettingsActivity.SettingsFragment

internal class ProfileDraft : ViewModel() {
    var selected: SyncProfile? = null
    val addresses = mutableMapOf<SyncProfile, String>()
}

class SyncProfileDialog : DialogFragment() {
    private val draft by viewModels<ProfileDraft>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_server_profile, null)
        val spinner = view.findViewById<Spinner>(R.id.server_alias_spinner)
        val alias = view.findViewById<EditText>(R.id.custom_alias_edit)
        val address = view.findViewById<EditText>(R.id.server_address_edit)
        val profiles = SyncProfile.entries
        val initial = draft.selected ?: SyncProfile.selected(prefs)
        alias.setText(prefs.getString("server_profile_custom_alias", ""))
        spinner.adapter = ArrayAdapter(
            context, android.R.layout.simple_spinner_dropdown_item, profiles.map { getString(it.label) }
        )

        fun display(profile: SyncProfile) {
            draft.selected = profile
            alias.isVisible = profile == SyncProfile.Custom
            val text = draft.addresses[profile] ?: prefs.getString("server_address_${profile.key}", "")
            address.setText(text)
            address.setSelection(address.length())
        }

        display(initial)
        address.doAfterTextChanged { draft.addresses[requireNotNull(draft.selected)] = it.toString() }
        spinner.setSelection(profiles.indexOf(initial))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = profiles[position]
                if (draft.selected != selected) display(selected)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.server_profile_title)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                settings.selectProfile(
                    profiles[spinner.selectedItemPosition], alias.text.toString().trim(), address.text.toString().trim()
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }
}

internal class AccountDraft : ViewModel() {
    var target: SyncTarget? = null
    var username: String? = null
    var password: String? = null
}

class SyncAccountDialog : DialogFragment() {
    private val draft by viewModels<AccountDraft>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val target = draft.target ?: SyncTarget.read(prefs.all).also { draft.target = it }
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_sync_account, null)
        val username = view.findViewById<EditText>(R.id.username_edit)
        val password = view.findViewById<EditText>(R.id.password_edit)
        // Retain drafts through rotation without putting credentials in saved instance state.
        username.setText(draft.username ?: target.username)
        password.setText(draft.password ?: target.password)
        username.doAfterTextChanged { draft.username = it.toString() }
        password.doAfterTextChanged { draft.password = it.toString() }
        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.sync_account_dialog_title)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                settings.saveAccount(target, username.text.toString(), password.text.toString())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }
}

class SyncStorageDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_storage_location, null)
        val path = view.findViewById<EditText>(R.id.storage_path_edit)
        path.setText(prefs.getString("download_path", ""))
        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.storage_location_title)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ -> settings.setDownloadPath(path.text.toString().trim()) }
            .setNeutralButton(R.string.storage_location_pick) { _, _ -> settings.pickDownloadDirectory() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }
}

class SyncFileSizeDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val state = SyncFilterPrefs.loadState(prefs)
        val units = SyncFilterPrefs.FileSizeUnit.entries
        val container = LinearLayout(context).apply {
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        val size = EditText(context).apply {
            id = android.R.id.edit
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.filter_max_file_size_title)
            setText(state.maxFileSizeValue?.toString().orEmpty())
        }
        val unit = Spinner(context).apply {
            id = android.R.id.text2
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, units.map { it.prefValue })
            setSelection(units.indexOf(state.maxFileSizeUnit))
        }
        container.addView(size, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = container.dp(12)
        })
        container.addView(unit, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.filter_max_file_size_title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val number = size.text.toString().toLongOrNull()?.takeIf { it > 0 }
                prefs.edit()
                    .putString(SyncFilterPrefs.PREF_FILTER_MAX_FILE_SIZE, number?.toString().orEmpty())
                    .putString(SyncFilterPrefs.PREF_FILTER_MAX_FILE_SIZE_UNIT, units[unit.selectedItemPosition].prefValue)
                    .apply()
            }
            .create()
    }
}
