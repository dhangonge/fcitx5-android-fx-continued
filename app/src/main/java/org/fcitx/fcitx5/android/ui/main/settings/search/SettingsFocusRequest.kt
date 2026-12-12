/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.search

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import java.util.UUID

@Parcelize
data class SettingsFocusRequest(
    val key: String,
    val requestId: String = UUID.randomUUID().toString()
) : Parcelable {
    companion object {
        const val STATE_KEY = "settings_focus_request"
    }
}
