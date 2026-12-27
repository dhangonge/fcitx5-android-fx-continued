/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.findNavController
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.modified.MyPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsPreferenceDecoration
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsPreferenceHighlighter
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsPage
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsFocusRequest
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding

abstract class PaddingPreferenceFragment : MyPreferenceFragment() {
    private var decoration: SettingsPreferenceDecoration? = null
    private var highlighter: SettingsPreferenceHighlighter? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Shared Preference fragments also live in legacy editors with isolated themes.
        if (activity !is MainActivity) return
        setDivider(null)
        decoration = SettingsPreferenceDecoration(listView)
        highlighter = SettingsPreferenceHighlighter(listView, decoration!!)
        if (this is org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeSettingsFragment) {
            parentFragmentManager.setFragmentResultListener(SettingsFocusRequest.STATE_KEY, viewLifecycleOwner) { _, bundle ->
                @Suppress("DEPRECATION")
                val request = bundle.getParcelable<SettingsFocusRequest>(SettingsFocusRequest.STATE_KEY)
                request?.let { highlighter?.focus(it) }
            }
        } else {
            findNavController().currentBackStackEntry?.savedStateHandle
                ?.getLiveData<SettingsFocusRequest>(SettingsFocusRequest.STATE_KEY)
                ?.observe(viewLifecycleOwner) { request ->
                    if (request != null) {
                        findNavController().currentBackStackEntry?.savedStateHandle
                            ?.remove<SettingsFocusRequest>(SettingsFocusRequest.STATE_KEY)
                        highlighter?.focus(request)
                    }
                }
        }
    }

    override fun onDestroyView() {
        highlighter?.close()
        highlighter = null
        decoration?.close()
        decoration = null
        super.onDestroyView()
    }

    protected open fun getPageTitle(): String? = null

    @CallSuper
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val content = super.onCreateView(inflater, container, savedInstanceState)
        listView.isNestedScrollingEnabled = true
        listView.applyNavBarInsetsBottomPadding()
        return if (activity is MainActivity && parentFragment is NavHostFragment) {
            settingsPage(content, getPageTitle())
        } else content
    }
}
