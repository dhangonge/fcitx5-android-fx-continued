/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.phrases

import android.content.ClipData
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.PopupMenu
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.phrases.PhraseBook
import org.fcitx.fcitx5.android.data.phrases.PhraseGroup
import org.fcitx.fcitx5.android.data.phrases.PhraseStore
import org.fcitx.fcitx5.android.data.phrases.SavedPhrase
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.input.clipboard.ClipboardButton
import org.fcitx.fcitx5.android.input.clipboard.ClipboardSearchDraft
import org.fcitx.fcitx5.android.input.clipboard.clipboardButtonRow
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.ui.main.PhraseEditorActivity
import org.fcitx.fcitx5.android.utils.clipboardManager
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.toast
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.setPaddingDp

internal class PhraseWindow : InputWindow.ExtendedInputWindow<PhraseWindow>() {
    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val windows: InputWindowManager by manager.must()
    override val title by lazy { context.getString(R.string.saved_phrases) }
    private var subscription: Job? = null
    private var listJob: Job? = null
    private var menu: PopupMenu? = null
    private var groupId: String? = null
    private var book = PhraseBook.Empty
    private val groups by lazy { context.frameLayout() }
    private val empty by lazy {
        context.textView {
            gravity = Gravity.CENTER
            setPaddingDp(24, 8, 24, 8)
            setTextColor(theme.altKeyTextColor)
            visibility = View.GONE
            setText(R.string.phrase_empty)
            setOnClickListener { PhraseEditorActivity.open(context, groupId = groupId) }
        }
    }
    private val adapter: PhraseAdapter by lazy {
        PhraseAdapter(theme, ::paste, ::showMenu) { ids ->
            val group = groupId
            update { it.reorder(group, ids) }
        }
    }
    private val list by lazy {
        context.recyclerView {
            layoutManager = LinearLayoutManager(context)
            adapter = this@PhraseWindow.adapter
        }
    }

    override fun onCreateView() = context.verticalLayout {
        setBackgroundColor(theme.barColor)
        add(groups, lParams(matchParent, wrapContent))
        add(frameLayout {
            add(list, FrameLayout.LayoutParams(matchParent, matchParent))
            add(empty, FrameLayout.LayoutParams(matchParent, matchParent))
        }, lParams(matchParent, 0) { weight = 1f })
    }

    override fun onCreateBarExtension() = context.horizontalLayout {
        fun button(icon: Int, label: Int, click: (View) -> Unit) {
            add(ToolButton(context, icon, theme).apply {
                contentDescription = context.getString(label)
                setOnClickListener(click)
            }, lParams(dp(40), dp(40)))
        }
        button(R.drawable.ic_baseline_search_24, R.string.phrase_search) {
            service.inputView?.openClipboardSearch(ClipboardSearchDraft.phrases(groupId))
        }
        button(R.drawable.ic_baseline_plus_24, R.string.phrase_add) {
            PhraseEditorActivity.open(context, groupId = groupId)
        }
        button(R.drawable.ic_baseline_more_horiz_24, R.string.status_area) { anchor ->
            popup(anchor) {
                item(R.string.library_group_add) { PhraseEditorActivity.open(context, editGroup = true) }
                book.groups.find { it.id == groupId }?.let { group -> groupActions(anchor, group) }
                item(R.string.phrase_transfer) { PhraseEditorActivity.open(context, transfer = true) }
            }
        }
    }

    override fun onAttached() {
        subscription = service.lifecycleScope.launch {
            PhraseStore.local.books.catch { context.toast(R.string.phrase_error) }.collectLatest {
                val newGroups = it.groups != book.groups || groups.childCount == 0
                book = it
                if (newGroups) {
                    groupId = groupId?.takeIf { id -> book.groups.any { it.id == id } }
                    bindGroups()
                }
                refresh()
            }
        }
    }

    private fun bindGroups() {
        val buttons = LinkedHashMap<String?, ClipboardButton>()
        fun addTab(group: PhraseGroup?) {
            val id = group?.id
            buttons[id] = ClipboardButton(context, theme, R.string.clipboard_category_all).apply {
                if (group != null) {
                    setTitle(group.name)
                    setOnLongClickListener { anchor ->
                        popup(anchor) { groupActions(anchor, group) }
                        true
                    }
                }
                setActive(groupId == id)
                setOnClickListener {
                    if (groupId != id) {
                        groupId = id
                        buttons.forEach { (key, value) -> value.setActive(key == id) }
                        refresh()
                    }
                }
            }
        }
        addTab(null)
        book.groups.forEach(::addTab)
        groups.removeAllViews()
        groups.apply { addView(clipboardButtonRow(context, buttons.values), matchParent, wrapContent) }
    }

    private fun refresh() {
        listJob?.cancel()
        val current = book
        val group = groupId
        listJob = service.lifecycleScope.launch {
            val rows = withContext(Dispatchers.Default) { current.filter(group) }
            adapter.submit(rows)
            empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun update(transform: (PhraseBook) -> PhraseBook) {
        service.lifecycleScope.launch {
            try {
                PhraseStore.local.update(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                context.toast(R.string.phrase_error)
                if (windows.isAttached(this@PhraseWindow)) refresh()
            }
        }
    }

    private fun paste(phrase: SavedPhrase) {
        if (windows.isAttached(this) && service.commitText(phrase.body)) windows.attachWindow(KeyboardWindow)
    }

    private fun popup(anchor: View, build: android.view.Menu.() -> Unit) {
        if (!anchor.isAttachedToWindow) return
        menu?.dismiss()
        menu = PopupMenu(context, anchor).apply {
            menu.build()
            setOnDismissListener { if (it === this@PhraseWindow.menu) this@PhraseWindow.menu = null }
            show()
        }
    }

    private fun confirm(anchor: View, question: Int, action: () -> Unit) = popup(anchor) {
        add(question).isEnabled = false
        add(android.R.string.cancel)
        item(R.string.delete) { action() }
    }

    private fun android.view.Menu.groupActions(anchor: View, group: PhraseGroup) {
        item(R.string.library_group_rename) { PhraseEditorActivity.open(context, groupId = group.id, editGroup = true) }
        item(R.string.library_group_delete) {
            confirm(anchor, R.string.phrase_remove_group) { update { it.removeGroup(group.id) } }
        }
    }

    private fun showMenu(anchor: View, phrase: SavedPhrase): Unit = popup(anchor) {
        item(R.string.edit) { PhraseEditorActivity.open(context, phraseId = phrase.id) }
        item(R.string.copy) { context.clipboardManager.setPrimaryClip(ClipData.newPlainText("", phrase.body)) }
        item(if (phrase.pinned) R.string.phrase_unpin else R.string.phrase_pin) {
            update { it.save(phrase.copy(pinned = !phrase.pinned), phrase) }
        }
        item(R.string.library_up) { adapter.nudge(phrase, -1) }
        item(R.string.library_down) { adapter.nudge(phrase, 1) }
        item(R.string.delete) { confirm(anchor, R.string.phrase_remove) { update { it.delete(phrase) } } }
    }

    override fun onDetached() {
        menu?.dismiss()
        listJob?.cancel()
        subscription?.cancel()
        list.adapter = null
    }
}
