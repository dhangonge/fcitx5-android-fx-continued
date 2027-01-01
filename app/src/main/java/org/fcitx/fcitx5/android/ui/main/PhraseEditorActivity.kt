/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ScrollView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.phrases.PhraseBook
import org.fcitx.fcitx5.android.data.phrases.PhraseStore
import org.fcitx.fcitx5.android.data.phrases.SavedPhrase
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar
import org.fcitx.fcitx5.android.utils.inputMethodManager
import org.fcitx.fcitx5.android.utils.toast
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

class PhraseEditorActivity : AppCompatActivity() {
    // Never put a draft or its source clipboard text in saved instance state.
    internal class Draft : ViewModel() {
        class Field(view: EditText) {
            val value = view.text.toString()
            val start = view.selectionStart
            val end = view.selectionEnd
            val focused = view.hasFocus()

            fun restore(view: EditText) {
                if (view is AutoCompleteTextView) view.setText(value, false) else view.setText(value)
                if (focused) view.requestFocus()
                if (start in 0..view.length() && end in 0..view.length()) view.setSelection(start, end)
            }
        }

        var fields: List<Field>? = null
        var original: SavedPhrase? = null
    }

    companion object {
        internal fun open(
            context: Context,
            phraseId: String? = null,
            clipboardId: Int? = null,
            groupId: String? = null,
            editGroup: Boolean = false,
            transfer: Boolean = false
        ) {
            context.startActivity(Intent(context, PhraseEditorActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("phrase", phraseId)
                if (clipboardId != null) putExtra("clipboard", clipboardId)
                putExtra("group", groupId)
                putExtra("editGroup", editGroup)
                putExtra("transfer", transfer)
            })
        }
    }

    private val store get() = PhraseStore.local
    private val draft by lazy { ViewModelProvider(this)[Draft::class.java] }
    private var fields: List<EditText>? = null
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        perform(R.string.phrase_import_error) {
            val incoming = withContext(Dispatchers.IO) {
                requireNotNull(contentResolver.openInputStream(uri)).use(PhraseBook::read)
            }
            MaterialAlertDialogBuilder(this)
                .setMessage(getString(R.string.phrase_merge, incoming.phrases.size))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.import_) { _, _ ->
                    perform { save { it.merge(incoming) } }
                }.show()
        }
    }
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        perform {
            withContext(Dispatchers.IO) {
                val bytes = store.read().bytes()
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }
            toast(R.string.saved)
            finish()
        }
    }

    private fun perform(error: Int = R.string.phrase_error, action: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(error)
            }
        }
    }

    private suspend fun save(action: (PhraseBook) -> PhraseBook) {
        store.update(action)
        toast(R.string.saved)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val transfer = intent.getBooleanExtra("transfer", false)
        val groupOnly = intent.getBooleanExtra("editGroup", false)
        val dialogMode = !transfer && !groupOnly
        if (!dialogMode) setTheme(R.style.Theme_FcitxSettings)
        super.onCreate(savedInstanceState)
        SettingsTheme.applyToActivity(this)
        if (!dialogMode) enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val phraseId = intent.getStringExtra("phrase")
        val form = verticalLayout { setPaddingDp(20, 12, 20, 16) }
        val submit = MaterialButton(this).apply {
            setText(R.string.save)
            isEnabled = false
        }
        if (dialogMode) {
            title = getString(if (phraseId == null) R.string.phrase_add else R.string.edit)
            val content = verticalLayout {
                add(textView {
                    text = title
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
                    setPaddingDp(24, 24, 24, 8)
                }, lParams(matchParent, wrapContent))
                add(form, lParams(matchParent, wrapContent))
                add(horizontalLayout {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    setPaddingDp(24, 8, 24, 16)
                    add(MaterialButton(this@PhraseEditorActivity, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        setText(android.R.string.cancel)
                        setOnClickListener { finish() }
                    }, lParams(wrapContent, wrapContent))
                    add(submit, lParams(wrapContent, wrapContent) { marginStart = dp(8) })
                }, lParams(matchParent, wrapContent))
            }
            setContentView(ScrollView(this).apply { addView(content, matchParent, wrapContent) })
            window.setLayout(
                minOf(dp(560), resources.displayMetrics.widthPixels - dp(48)),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
        } else {
            val toolbar = MaterialToolbar(this)
            val scroll = ScrollView(this).apply { addView(form, matchParent, wrapContent) }
            setContentView(verticalLayout {
                add(toolbar, lParams(matchParent, wrapContent))
                add(scroll, lParams(matchParent, 0) { weight = 1f })
            })
            bindSettingsToolbar(toolbar, scroll)
        }
        if (transfer) {
            form.addView(MaterialButton(this).apply {
                setText(R.string.import_)
                setOnClickListener { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            })
            form.addView(MaterialButton(this).apply {
                setText(R.string.export)
                setOnClickListener {
                    MaterialAlertDialogBuilder(context)
                        .setMessage(R.string.phrase_export_summary)
                        .setPositiveButton(R.string.export) { _, _ -> export.launch("phrases.json") }
                        .setNegativeButton(android.R.string.cancel, null).show()
                }
            })
            return
        }

        val groupId = intent.getStringExtra("group")
        val clipboardId = intent.getIntExtra("clipboard", -1)
        val titleInput = EditText(this).apply { setHint(R.string.phrase_title) }
        val group = AutoCompleteTextView(this).apply {
            setHint(if (groupOnly) R.string.library_group_name else R.string.phrase_group)
        }
        val body = EditText(this).apply {
            setHint(R.string.phrase_body)
            minLines = 4
            maxLines = 12
            gravity = Gravity.START or Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val inputs = listOf(titleInput, body, group)
        inputs.forEach { field ->
            field.isEnabled = false
            field.isSaveEnabled = false
            field.imeOptions = field.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            if (dialogMode) field.imeOptions = field.imeOptions or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            if (field !== body) field.isSingleLine = true
        }
        if (!groupOnly) {
            form.addView(titleInput)
            form.addView(body)
        }
        form.addView(group)
        if (!dialogMode) form.addView(submit)
        title = getString(when {
            groupOnly && groupId == null -> R.string.library_group_add
            groupOnly -> R.string.library_group_rename
            phraseId == null -> R.string.phrase_add
            else -> R.string.edit
        })
        perform {
            val book = store.read()
            val retained = draft.fields
            val original = if (retained != null) draft.original
                else phraseId?.let { id -> book.phrases.first { it.id == id } }
            if (!groupOnly) {
                group.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, book.groups.map { it.name }))
                group.setOnClickListener { group.showDropDown() }
            }
            if (retained == null) {
                val fromClip = if (clipboardId > 0) {
                    requireNotNull(ClipboardManager.get(clipboardId)?.takeUnless { it.attachment }).text
                } else ""
                val groupName = book.groups.find { it.id == (original?.groupId ?: groupId) }?.name.orEmpty()
                titleInput.setText(original?.title.orEmpty())
                body.setText(original?.body ?: fromClip)
                group.setText(groupName, false)
                draft.original = original
            }
            inputs.forEachIndexed { i, field ->
                field.isEnabled = true
                retained?.get(i)?.restore(field)
            }
            draft.fields = null
            fields = inputs
            if (dialogMode && retained == null) {
                body.requestFocus()
                body.post { inputMethodManager.showSoftInput(body, InputMethodManager.SHOW_IMPLICIT) }
            }
            val id = original?.id ?: PhraseBook.newId()
            submit.isEnabled = true
            submit.setOnClickListener {
                val name = group.text.toString().trim()
                val text = body.text.toString()
                val label = titleInput.text.toString().trim()
                if (groupOnly && (name.isBlank() || book.groups.any { it.id != groupId && it.name.equals(name, true) })) {
                    group.error = getString(R.string.library_group_invalid)
                    return@setOnClickListener
                }
                if (!groupOnly && text.isBlank()) {
                    body.error = getString(R.string.phrase_body)
                    return@setOnClickListener
                }
                submit.isEnabled = false
                perform {
                    try {
                        save { current ->
                            if (groupOnly) return@save current.setGroup(groupId, name)
                            val existing = current.groups.find { it.name.equals(name, ignoreCase = true) }
                            val updated = if (name.isNotEmpty() && existing == null) current.setGroup(null, name) else current
                            val target = if (name.isEmpty()) null else existing?.id ?: updated.groups.last().id
                            updated.save(SavedPhrase(id, label, text, target, original?.pinned ?: false), original)
                        }
                    } finally {
                        submit.isEnabled = true
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        fields?.let { draft.fields = it.map { field -> Draft.Field(field) } }
        super.onSaveInstanceState(outState)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
