/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.catalog

sealed interface SettingsTarget {
    data class Route(val id: String) : SettingsTarget
    data class Section(val id: String) : SettingsTarget
    data class Activity(val id: ActivityId) : SettingsTarget
    enum class ActivityId { ICON_THEME }
}
