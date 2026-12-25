/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.modified

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.design.hasMaterial3Theme
import org.fcitx.fcitx5.android.ui.main.settings.design.materialPreferenceContext

class MySwitchPreference(context: Context) : SwitchPreferenceCompat(context) {
    init {
        // Adapter inflates widgets using the RecyclerView context, not Preference.context.
        if (context.hasMaterial3Theme()) {
            widgetLayoutResource = R.layout.preference_widget_material_switch
        }
    }
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.setOnLongClickListener {
            MaterialAlertDialogBuilder(context.materialPreferenceContext())
                .setTitle(title ?: "Preference")
                .setMessage(R.string.whether_reset_switch_preference)
                .setNegativeButton(android.R.string.cancel) { _, _ -> }
                .setPositiveButton(R.string.reset) { _, _ -> restore() }
                .show()
            true
        }
    }
}