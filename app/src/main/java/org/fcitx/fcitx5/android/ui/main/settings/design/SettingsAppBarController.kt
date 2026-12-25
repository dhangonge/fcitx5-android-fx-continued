/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.ActivityMainBinding

class SettingsAppBarController(
    private val activity: AppCompatActivity,
    private val binding: ActivityMainBinding
) {
    private var mode = SettingsAppBarMode.STANDARD
    private var title: CharSequence = ""

    fun setMode(mode: SettingsAppBarMode) {
        stopScrolling(binding.navHostFragment)
        this.mode = mode
        val home = mode == SettingsAppBarMode.HOME
        binding.collapsingToolbar.apply {
            isTitleEnabled = home
            updateLayoutParams<AppBarLayout.LayoutParams> {
                height = resources.getDimensionPixelSize(
                    if (home) R.dimen.settings_appbar_expanded_height
                    else R.dimen.settings_toolbar_height
                )
                scrollFlags = if (home) {
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                        AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED or
                        AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
                } else 0
            }
        }
        binding.appBar.setExpanded(home, false)
        binding.appBar.setLifted(false)
        setTitle(title)
    }

    fun setTitle(title: CharSequence) {
        this.title = title
        val home = mode == SettingsAppBarMode.HOME
        activity.supportActionBar?.title = if (home) "" else title
        binding.collapsingToolbar.title = if (home) title else null
    }

    fun setLiftOnScroll(enabled: Boolean) {
        binding.appBar.isLiftOnScroll = enabled
        if (!enabled) binding.appBar.setLifted(false)
    }

    private fun stopScrolling(view: View) {
        if (view is RecyclerView) view.stopScroll()
        ViewCompat.stopNestedScroll(view, ViewCompat.TYPE_TOUCH)
        ViewCompat.stopNestedScroll(view, ViewCompat.TYPE_NON_TOUCH)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) stopScrolling(view.getChildAt(index))
        }
    }
}
