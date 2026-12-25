/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.enableEdgeToEdge
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

class LayoutFileProfileInputActivity : AppCompatActivity() {
    data class ResultPayload(
        val action: String,
        val profile: String,
        val copyCurrent: Boolean
    )

    companion object {
        const val EXTRA_ACTION = "action"
        const val EXTRA_INITIAL_PROFILE = "initial_profile"
        const val EXTRA_SHOW_COPY_SWITCH = "show_copy_switch"
        const val EXTRA_COPY_CURRENT_DEFAULT = "copy_current_default"
        const val EXTRA_RESULT_PROFILE = "result_profile"
        const val EXTRA_RESULT_COPY_CURRENT = "result_copy_current"

        const val ACTION_CREATE = "create"
        const val ACTION_RENAME = "rename"
        private const val MENU_SAVE_ID = 9001
        @Volatile
        private var pendingResultPayload: ResultPayload? = null

        fun consumePendingResultPayload(): ResultPayload? {
            val payload = pendingResultPayload
            pendingResultPayload = null
            return payload
        }
    }

    private val toolbar by lazy { MaterialToolbar(this) }

    private val formScroll by lazy {
        android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
    }

    private val root by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar, LinearLayout.LayoutParams(matchParent, wrapContent))
            addView(formScroll, LinearLayout.LayoutParams(matchParent, 0, 1f))
        }
    }

    private lateinit var profileInput: TextInputEditText
    private var copySwitch: MaterialSwitch? = null
    private lateinit var action: String

    private val content by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)

            val inputLayout = TextInputLayout(this@LayoutFileProfileInputActivity).apply {
                hint = getString(R.string.text_keyboard_layout_file_name)
                helperText = getString(R.string.text_keyboard_layout_file_name_hint)
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            }
            profileInput = TextInputEditText(inputLayout.context).apply { isSingleLine = true }
            inputLayout.addView(profileInput, LinearLayout.LayoutParams(matchParent, wrapContent))
            addView(inputLayout, LinearLayout.LayoutParams(matchParent, wrapContent))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsTheme.applyDynamicColors(this)
        enableEdgeToEdge()
        setContentView(root)
        bindSettingsToolbar(toolbar, formScroll)

        action = intent.getStringExtra(EXTRA_ACTION) ?: ACTION_CREATE
        supportActionBar?.title = if (action == ACTION_RENAME) {
            getString(R.string.text_keyboard_layout_file_rename)
        } else {
            getString(R.string.text_keyboard_layout_file_create)
        }

        val initial = intent.getStringExtra(EXTRA_INITIAL_PROFILE).orEmpty()
        if (initial.isNotBlank()) {
            profileInput.setText(initial)
            profileInput.setSelection(initial.length)
        }

        if (intent.getBooleanExtra(EXTRA_SHOW_COPY_SWITCH, false)) {
            copySwitch = MaterialSwitch(this).apply {
                text = getString(R.string.text_keyboard_layout_file_copy_current)
                isChecked = intent.getBooleanExtra(EXTRA_COPY_CURRENT_DEFAULT, true)
            }
            content.addView(
                copySwitch,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        content.addView(MaterialButton(this).apply {
            setText(R.string.save)
            setOnClickListener { submitAndFinish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_SAVE_ID, Menu.NONE, getString(R.string.save))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            MENU_SAVE_ID -> {
                submitAndFinish()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun submitAndFinish() {
        val raw = profileInput.text?.toString().orEmpty()
        val normalized = UserConfigFiles.normalizeTextKeyboardLayoutProfile(raw)
        if (normalized == null) {
            Toast.makeText(this, getString(R.string.text_keyboard_layout_file_name_invalid), Toast.LENGTH_SHORT).show()
            return
        }
        val data = Intent().apply {
            putExtra(EXTRA_ACTION, action)
            putExtra(EXTRA_RESULT_PROFILE, normalized)
            putExtra(EXTRA_RESULT_COPY_CURRENT, copySwitch?.isChecked ?: true)
        }
        pendingResultPayload = ResultPayload(
            action = action,
            profile = normalized,
            copyCurrent = copySwitch?.isChecked ?: true
        )
        setResult(RESULT_OK, data)
        finish()
    }
}
