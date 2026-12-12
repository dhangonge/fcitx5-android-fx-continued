/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.app.Dialog
import android.os.Bundle
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import splitties.dimensions.dp

/** Keep filter validation and editor state while using a Material dialog. */
class SyncEditTextPreferenceDialogFragment : DialogFragment() {
    private lateinit var input: TextInputEditText

    @Suppress("DEPRECATION", "RestrictedApi")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val host = targetFragment as PreferenceFragmentCompat
        val preference = host.findPreference<EditTextPreference>(requireArguments().getString(KEY)!!)!!
        val field = TextInputLayout(requireContext()).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        input = TextInputEditText(field.context).apply {
            id = android.R.id.edit
            setText(savedInstanceState?.getString(TEXT) ?: preference.text)
            setSelection(text?.length ?: 0)
        }
        field.addView(input)
        preference.onBindEditTextListener?.onBindEditText(input)
        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(preference.dialogTitle)
            .setMessage(preference.dialogMessage)
            .setView(field)
            .setNegativeButton(preference.negativeButtonText, null)
            .setPositiveButton(preference.positiveButtonText) { _, _ ->
                val value = input.text?.toString().orEmpty()
                if (preference.callChangeListener(value)) preference.text = value
            }
            .create()
    }

    override fun onStart() {
        super.onStart()
        input.requestFocus()
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(TEXT, input.text?.toString())
        super.onSaveInstanceState(outState)
    }

    companion object {
        private const val KEY = "key"
        private const val TEXT = "text"

        fun newInstance(key: String) = SyncEditTextPreferenceDialogFragment().apply {
            arguments = Bundle().apply { putString(KEY, key) }
        }
    }
}
