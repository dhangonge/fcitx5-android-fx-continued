/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.fragment.findNavController
import androidx.transition.Slide
import com.google.android.material.appbar.MaterialToolbar
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.FragmentSettingsHomeBinding
import org.fcitx.fcitx5.android.databinding.FragmentSettingsPageBinding
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.MainFragment
import org.fcitx.fcitx5.android.utils.AppUtil

internal val Fragment.settingsToolbar: MaterialToolbar
    get() = requireView().findViewById(R.id.toolbar)

/** Keep the app bar and list in one opaque transition group, including on back navigation. */
internal fun Fragment.settingsPage(
    content: View,
    title: CharSequence? = null,
    liftOnScroll: Boolean = true
): View {
    val activity = requireActivity() as MainActivity
    val root = if (this is MainFragment) {
        val home = FragmentSettingsHomeBinding.inflate(layoutInflater)
        home.collapsingToolbar.title = AppUtil.appLabel(activity)
        home.root
    } else {
        val page = FragmentSettingsPageBinding.inflate(layoutInflater)
        page.toolbar.title = title ?: findNavController().currentDestination?.label
        page.appBar.isLiftOnScroll = liftOnScroll
        page.root
    }
    root.findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
        activity.onSupportNavigateUp()
    }
    val container = root.findViewById<ViewGroup>(R.id.settings_content)
    container.addView(content)
    // Some list editors reuse their content view when restored from the back stack.
    viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            container.removeView(content)
        }
    })
    fun slide(edge: Int) = Slide(edge)
        .setDuration(240L)
        .setInterpolator(AnimationUtils.loadInterpolator(activity, android.R.interpolator.fast_out_slow_in))
    if (this !is MainFragment) enterTransition = slide(Gravity.END)
    exitTransition = slide(Gravity.START)
    return root
}
