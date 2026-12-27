/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import java.util.concurrent.TimeUnit
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsPage
import splitties.views.dsl.core.frameLayout

abstract class ProgressFragment : Fragment() {

    private lateinit var root: FrameLayout

    @Volatile
    protected var isInitialized = false
        private set

    abstract suspend fun initialize(): View

    protected open fun getPageTitle(): String? = null

    protected val viewModel: MainViewModel by activityViewModels()

    protected val fcitx
        get() = viewModel.fcitx

    final override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        isInitialized = false
        root = requireContext().frameLayout()
        return settingsPage(root, getPageTitle())
    }

    final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Wait for the initial list, bounded by the loading dialog's threshold.
        val threshold = 200L
        postponeEnterTransition(threshold, TimeUnit.MILLISECONDS)
        viewLifecycleOwner.lifecycleScope.withLoadingDialog(requireContext(), threshold = threshold) {
            val newView = initialize()
            isInitialized = true
            root.addView(newView)
            startPostponedEnterTransition()
        }
    }
}
