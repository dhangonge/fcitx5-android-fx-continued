/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardTabs
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardGroup
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsDialogIme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar
import org.fcitx.fcitx5.android.utils.item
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

class ClipboardCategoryActivity : AppCompatActivity() {
    companion object {
        internal fun open(context: Context, ids: List<Int> = emptyList()) {
            context.startActivity(Intent(context, ClipboardCategoryActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("entries", ids.toIntArray())
            })
        }
    }

    private val ids by lazy { intent.getIntArrayExtra("entries")?.toList().orEmpty() }
    private var tabs = ClipboardTabs()
    private val selected = mutableSetOf<Long>()
    private var original = emptySet<Long>()
    private var selectionReady = false
    private var loaded = false
    private val membershipButtons = mutableListOf<MaterialButton>()
    private val adapter = GroupAdapter()
    private var saving = false
    private val adding get() = ids.isNotEmpty()

    private fun perform(action: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                adapter.replace(tabs.groups)
                toast(R.string.clipboard_group_failure)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsTheme.applyToActivity(this)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val toolbar = MaterialToolbar(this)
        if (adding) title = getString(R.string.clipboard_file_items)
        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@ClipboardCategoryActivity.adapter
            if (!adding) this@ClipboardCategoryActivity.adapter.drag.attachToRecyclerView(this)
        }
        val content = verticalLayout {
            setPaddingDp(16, 4, 16, 8)
            add(textView {
                text = if (adding) getString(R.string.clipboard_file_hint, ids.size)
                else getString(R.string.clipboard_organize_hint)
                setPaddingDp(0, 4, 0, 8)
            }, lParams(matchParent, wrapContent))
            add(horizontalLayout {
                add(MaterialButton(context).apply {
                    setText(R.string.clipboard_add_group)
                    setOnClickListener { edit(null) }
                }, lParams(0, wrapContent) { weight = 1f })
                if (!adding) add(MaterialButton(context).apply {
                    setText(R.string.clipboard_visible_groups)
                    setOnClickListener { visibilityDialog() }
                }, lParams(0, wrapContent) { weight = 1f; marginStart = dp(8) })
            }, lParams(matchParent, wrapContent))
            add(list, lParams(matchParent, 0) { weight = 1f })
            if (adding) {
                if (ids.size > 1) add(MaterialButton(context).apply {
                    setText(R.string.clipboard_remove_selected)
                    setOnClickListener { applyMembership(remove = true) }
                    membershipButtons.add(this)
                }, lParams(matchParent, wrapContent))
                add(MaterialButton(context).apply {
                    setText(if (ids.size == 1) R.string.save else R.string.clipboard_add_selected)
                    setOnClickListener { applyMembership(remove = false) }
                    membershipButtons.add(this)
                }, lParams(matchParent, wrapContent))
            }
        }
        setContentView(verticalLayout {
            add(toolbar, lParams(matchParent, wrapContent))
            add(content, lParams(matchParent, 0) { weight = 1f })
        })
        bindSettingsToolbar(toolbar, content)
        savedInstanceState?.getLongArray("selection")?.let {
            selected.addAll(it.toList())
            selectionReady = true
        }
        updateMembershipButtons()
        perform {
            if (ids.size == 1) original = ClipboardManager.groupsForEntry(ids.single()).toSet()
            if (!selectionReady) selected.addAll(original)
            selectionReady = true
            ClipboardManager.tabs().collect {
                tabs = it
                selected.retainAll(it.groups.map { group -> group.id }.toSet())
                loaded = true
                updateMembershipButtons()
                adapter.replace(it.groups)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Rotation can preempt the initial database read. An absent selection and a
        // deliberate removal from every group must stay distinguishable.
        if (selectionReady) outState.putLongArray("selection", selected.toLongArray())
        super.onSaveInstanceState(outState)
    }

    private fun updateMembershipButtons() {
        val enabled = loaded && !saving && (ids.size == 1 || selected.isNotEmpty())
        membershipButtons.forEach { it.isEnabled = enabled }
    }

    private fun applyMembership(remove: Boolean) {
        if (!loaded || saving || (ids.size > 1 && selected.isEmpty())) return
        val addIds = if (remove) emptySet() else selected - original
        val removeIds = if (remove) selected.toSet() else original - selected
        saving = true
        updateMembershipButtons()
        perform {
            try {
                ClipboardManager.setMembership(ids, addIds, removeIds)
                toast(R.string.saved)
                finish()
            } finally {
                saving = false
                updateMembershipButtons()
            }
        }
    }

    private fun visibilityDialog() {
        val builtIns = ClipboardCategory.entries
        val checked = BooleanArray(builtIns.size) { builtIns[it].name !in tabs.hidden }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clipboard_visible_groups)
            .setMultiChoiceItems(builtIns.map { getString(it.titleRes) }.toTypedArray(), checked) { dialog, i, show ->
                if (!show && checked.none { it }) {
                    checked[i] = true
                    (dialog as androidx.appcompat.app.AlertDialog).listView.setItemChecked(i, true)
                    toast(R.string.clipboard_one_category)
                } else {
                    perform { ClipboardManager.setCategoryVisible(builtIns[i], show) }
                }
            }.setPositiveButton(android.R.string.ok, null).show()
    }

    private fun edit(group: ClipboardGroup?) {
        val name = EditText(this).apply {
            setHint(R.string.clipboard_group)
            setText(group?.name)
            isSingleLine = true
            isSaveEnabled = false
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setSelectAllOnFocus(true)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (group == null) R.string.clipboard_add_group else R.string.clipboard_rename_group)
            .setView(verticalLayout {
                setPaddingDp(24, 4, 24, 0)
                add(name, lParams(matchParent, wrapContent))
            })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save, null).show()
        dialog.bindSettingsDialogIme()
        val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val label = name.text.toString().trim()
            if (label.isEmpty() || tabs.groups.any { it.id != group?.id && it.name.equals(label, true) } ||
                ClipboardCategory.entries.any { getString(it.titleRes).equals(label, true) }
            ) {
                name.error = getString(R.string.library_group_invalid)
            } else {
                save.isEnabled = false
                perform {
                    try {
                        val id = ClipboardManager.saveGroup(group?.id, label)
                        if (adding && group == null) {
                            selected.add(id)
                            updateMembershipButtons()
                            adapter.replace(tabs.groups)
                        }
                        dialog.dismiss()
                    } finally {
                        save.isEnabled = true
                    }
                }
            }
        }
        name.setOnEditorActionListener { _, _, _ -> save.performClick() }
        name.requestFocus()
    }

    private fun actions(anchor: View, group: ClipboardGroup) {
        PopupMenu(this, anchor).apply {
            menu.item(R.string.clipboard_rename_group) { edit(group) }
            menu.item(R.string.library_up) { adapter.nudge(group, -1) }
            menu.item(R.string.library_down) { adapter.nudge(group, 1) }
            menu.item(R.string.clipboard_delete_group) {
                MaterialAlertDialogBuilder(this@ClipboardCategoryActivity)
                    .setTitle(group.name)
                    .setMessage(R.string.clipboard_remove_group_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        perform { ClipboardManager.removeGroup(group.id) }
                    }.show()
            }
        }.show()
    }

    private inner class GroupHolder(row: LinearLayout) : RecyclerView.ViewHolder(row) {
        val label = MaterialCheckBox(row.context)
        val handle = ImageButton(row.context)

        @SuppressLint("ClickableViewAccessibility")
        fun setup() = with(itemView as LinearLayout) {
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(matchParent, wrapContent)
            if (!adding) {
                label.buttonDrawable = null
                label.setPaddingDp(4, 0, 4, 0)
                handle.setImageResource(R.drawable.ic_baseline_drag_handle_24)
                handle.setColorFilter(label.currentTextColor)
                handle.background = null
                handle.contentDescription = getString(R.string.library_drag)
                handle.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN && bindingAdapterPosition >= 0) {
                        adapter.drag.startDrag(this@GroupHolder)
                    }
                    true
                }
                add(handle, lParams(dp(48), dp(48)))
            }
            label.minimumHeight = dp(52)
            add(label, lParams(0, wrapContent) { weight = 1f })
            if (!adding) add(ImageButton(context).apply {
                setImageResource(R.drawable.ic_baseline_more_horiz_24)
                setColorFilter(label.currentTextColor)
                contentDescription = getString(R.string.clipboard_manage_groups)
                background = null
                setOnClickListener { v -> adapter.at(bindingAdapterPosition)?.let { actions(v, it) } }
            }, lParams(dp(48), dp(48)))
        }
    }

    private inner class GroupAdapter : RecyclerView.Adapter<GroupHolder>() {
        private val items = mutableListOf<ClipboardGroup>()
        private var changed = false
        val drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun isLongPressDragEnabled() = false
            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
            override fun onMove(
                list: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder
            ): Boolean = move(from.bindingAdapterPosition, to.bindingAdapterPosition)

            override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(list, holder)
                persistOrder()
            }
        })

        fun at(index: Int) = items.getOrNull(index)

        private fun move(from: Int, to: Int): Boolean {
            if (from !in items.indices || to !in items.indices) return false
            items.add(to, items.removeAt(from))
            changed = true
            notifyItemMoved(from, to)
            return true
        }

        fun nudge(group: ClipboardGroup, delta: Int) {
            val from = items.indexOf(group)
            if (move(from, from + delta)) persistOrder()
        }

        private fun persistOrder() {
            if (!changed) return
            changed = false
            val ids = items.map { it.id }
            perform { ClipboardManager.reorderGroups(ids) }
        }

        @SuppressLint("NotifyDataSetChanged")
        fun replace(groups: List<ClipboardGroup>) {
            changed = false
            items.clear()
            items.addAll(groups)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            GroupHolder(LinearLayout(parent.context)).apply { setup() }

        override fun onBindViewHolder(holder: GroupHolder, position: Int) {
            val group = items[position]
            holder.label.apply {
                text = group.name
                isChecked = group.id in selected
                setOnClickListener {
                    if (!adding) {
                        isChecked = false
                        actions(this, group)
                    } else {
                        if (isChecked) selected.add(group.id) else selected.remove(group.id)
                        updateMembershipButtons()
                    }
                }
            }
        }

        override fun getItemCount() = items.size
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
