/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.catalog

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.navigation.NavController
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.icon.IconThemeListActivity
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsFocusRequest
import org.fcitx.fcitx5.android.utils.navigateWithAnim

object SettingsNavigator {
    fun open(activity: AppCompatActivity, nav: NavController, target: SettingsTarget, focusKey: String? = null) {
        if (target is SettingsTarget.Activity) {
            when (target.id) {
                SettingsTarget.ActivityId.ICON_THEME -> activity.startActivity(Intent(activity, IconThemeListActivity::class.java))
            }
            return
        }
        val route: SettingsRoute = when (target) {
            is SettingsTarget.Section -> SettingsRoute.Section(target.id)
            is SettingsTarget.Route -> when (target.id) {
                "input" -> SettingsRoute.InputMethodList
                "addons" -> SettingsRoute.AddonList
                "theme" -> SettingsRoute.Theme
                "candidates" -> SettingsRoute.CandidatesWindow
                "clipboard" -> SettingsRoute.Clipboard
                "symbols" -> SettingsRoute.Symbol
                "plugins" -> SettingsRoute.Plugin
                "backup" -> SettingsRoute.Backup
                "about" -> SettingsRoute.About
                "developer" -> SettingsRoute.Developer
                "global" -> SettingsRoute.GlobalConfig
                else -> error("Unregistered settings target: ${target.id}")
            }
            is SettingsTarget.Activity -> return
        }
        nav.navigateWithAnim(route)
        if (focusKey != null) {
            nav.currentBackStackEntry?.savedStateHandle?.set(SettingsFocusRequest.STATE_KEY, SettingsFocusRequest(focusKey))
        }
    }
}
