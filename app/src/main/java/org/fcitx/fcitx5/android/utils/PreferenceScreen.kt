/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import android.content.Context
import org.fcitx.fcitx5.android.R
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import splitties.resources.drawable
import splitties.resources.styledColor

fun PreferenceScreen.addCategory(title: String, block: PreferenceCategory.() -> Unit) {
    val category = PreferenceCategory(context).apply {
        isIconSpaceReserved = false
        setTitle(title)
    }
    addPreference(category)
    block.invoke(category)
}

fun PreferenceScreen.addCategory(@StringRes title: Int, block: PreferenceCategory.() -> Unit) {
    addCategory(context.getString(title), block)
}

fun Preference.setup(
    title: String,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null
) {
    isPersistent = false
    isSingleLineTitle = false
    setTitle(title)
    setSummary(summary)
    if (icon == null) {
        isIconSpaceReserved = false
    } else {
        setIcon(context.drawable(icon)?.apply {
            setTint(context.styledColor(android.R.attr.colorControlNormal))
        })
    }
    onClick?.also {
        setOnPreferenceClickListener { _ ->
            it.invoke()
            true
        }
    }
}

fun PreferenceGroup.addPreference(
    title: String,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null
): Preference = Preference(context).apply {
    setup(title, summary, icon, onClick)
}.also { addPreference(it) }

fun PreferenceGroup.addPreference(
    @StringRes title: Int,
    summary: String,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null
): Preference = addPreference(context.getString(title), summary, icon, onClick).apply {
    key = stableUiKey(title)
}

fun PreferenceGroup.addPreference(
    @StringRes title: Int,
    @StringRes summary: Int? = null,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null
): Preference = addPreference(context.getString(title), summary?.let(context::getString), icon, onClick).apply {
    key = stableUiKey(title)
}

class LongClickPreference(context: Context) : Preference(context) {
    private var onLongClick: (() -> Unit)? = null

    fun setOnPreferenceLongClickListener(callback: (() -> Unit)? = null) {
        onLongClick = callback
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.setOnLongClickListener {
            onLongClick?.invoke()
            true
        }
    }
}

fun PreferenceGroup.addPreference(
    @StringRes title: Int,
    @StringRes summary: Int? = null,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
): Preference = LongClickPreference(context).apply {
        key = stableUiKey(title)
        setup(context.getString(title), summary?.let { context.getString(it) }, icon, onClick)
        setOnPreferenceLongClickListener(onLongClick)
}.also { addPreference(it) }

private fun Preference.stableUiKey(title: Int): String = when (title) {
    R.string.browse_user_data_dir -> "action_browse_user_data"
    R.string.export_user_data -> "action_export_user_data"
    R.string.import_user_data -> "action_import_user_data"
    R.string.real_time_logs -> "action_real_time_logs"
    R.string.restart_fcitx_instance -> "action_restart_fcitx"
    R.string.delete_and_sync_data -> "action_rebuild_data"
    R.string.clear_clb_db -> "action_clear_clipboard"
    R.string.capture_heap_dump -> "action_heap_dump"
    R.string.privacy_policy -> "action_privacy"
    R.string.open_source_licenses -> "action_open_source"
    R.string.source_code -> "action_source"
    R.string.license -> "action_license"
    R.string.build_git_hash -> "about_git_hash"
    R.string.build_time -> "about_build_time"
    R.string.settings_check_update -> "action_check_update"
    R.string.faq -> "action_faq"
    else -> "ui_${context.resources.getResourceEntryName(title)}"
}
