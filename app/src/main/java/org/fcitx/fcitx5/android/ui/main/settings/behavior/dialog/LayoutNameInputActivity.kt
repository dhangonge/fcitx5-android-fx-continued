/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.enableEdgeToEdge
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsColor
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

class LayoutNameInputActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_LABEL = "label"
        const val EXTRA_HINT = "hint"
        const val EXTRA_INITIAL_VALUE = "initial_value"
        const val EXTRA_COPY_SOURCE_OPTIONS = "copy_source_options"
        const val EXTRA_COPY_SOURCE_DEFAULT = "copy_source_default"
        const val EXTRA_RESULT_LAYOUT_NAME = "result_layout_name"
        const val EXTRA_RESULT_COPY_SOURCE = "result_copy_source"

        private const val MENU_SAVE_ID = 9101
    }

    private val toolbar by lazy { MaterialToolbar(this) }

    private val formScroll by lazy {
        android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
    }

    private lateinit var input: TextInputEditText
    private var copySourceSpinner: Spinner? = null
    private var copySources: List<String> = emptyList()

    private val content by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)

            val inputLayout = TextInputLayout(this@LayoutNameInputActivity).apply {
                hint = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank {
                    getString(R.string.text_keyboard_layout_layout_name)
                }
                helperText = intent.getStringExtra(EXTRA_HINT).orEmpty().ifBlank {
                    getString(R.string.text_keyboard_layout_layout_name_hint)
                }
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            }
            input = TextInputEditText(inputLayout.context).apply {
                isSingleLine = true
                setText(intent.getStringExtra(EXTRA_INITIAL_VALUE).orEmpty())
                setSelection(text?.length ?: 0)
            }
            inputLayout.addView(input, LinearLayout.LayoutParams(matchParent, wrapContent))
            addView(inputLayout, LinearLayout.LayoutParams(matchParent, wrapContent))

            copySources = intent.getStringArrayListExtra(EXTRA_COPY_SOURCE_OPTIONS)?.toList().orEmpty()
            if (copySources.isNotEmpty()) {
                addView(TextView(this@LayoutNameInputActivity).apply {
                    text = getString(R.string.text_keyboard_layout_copy_from)
                    textSize = 13f
                    setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                    setPadding(0, dp(12), 0, 0)
                })
                val adapter = ArrayAdapter(
                    this@LayoutNameInputActivity,
                    android.R.layout.simple_spinner_item,
                    copySources
                )
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                copySourceSpinner = Spinner(this@LayoutNameInputActivity).apply {
                    this.adapter = adapter
                    val defaultValue = intent.getStringExtra(EXTRA_COPY_SOURCE_DEFAULT).orEmpty()
                    val defaultIndex = copySources.indexOf(defaultValue).takeIf { it >= 0 } ?: 0
                    setSelection(defaultIndex)
                }
                addView(copySourceSpinner, LinearLayout.LayoutParams(matchParent, wrapContent))
            }
        }
    }

    private val root by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar, LinearLayout.LayoutParams(matchParent, wrapContent))
            addView(formScroll, LinearLayout.LayoutParams(matchParent, 0, 1f))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsTheme.applyDynamicColors(this)
        enableEdgeToEdge()
        setContentView(root)
        bindSettingsToolbar(toolbar, formScroll)
        supportActionBar?.title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank {
            getString(R.string.text_keyboard_layout_add_layout)
        }

        content.addView(MaterialButton(this).apply {
            setText(R.string.save)
            setOnClickListener { submitAndFinish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
    }

    private fun submitAndFinish() {
        val name = input.text?.toString().orEmpty().trim()
        if (name.isEmpty()) {
            Toast.makeText(this, getString(R.string.text_keyboard_layout_name_empty), Toast.LENGTH_SHORT).show()
            return
        }
        setResult(RESULT_OK, Intent().apply {
            putExtra(EXTRA_RESULT_LAYOUT_NAME, name)
            copySourceSpinner?.selectedItem?.toString()?.let {
                putExtra(EXTRA_RESULT_COPY_SOURCE, it)
            }
        })
        finish()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_SAVE_ID, Menu.NONE, getString(R.string.save))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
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
}
