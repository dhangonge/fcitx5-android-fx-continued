/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.core.view.MenuProvider
import androidx.navigation.fragment.findNavController
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.FragmentSettingsHomeBinding
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsNavigator
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsSearchController
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.navigateWithAnim

class MainFragment : PaddingPreferenceFragment() {

    override fun onViewCreated(
        view: View, savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)
        val binding = FragmentSettingsHomeBinding.bind(view)
        SettingsSearchController(
            requireActivity() as MainActivity, binding, viewLifecycleOwner, findNavController()
        )
        binding.toolbar.addMenuProvider(AboutMenuProvider(), viewLifecycleOwner)
    }

    private inner class AboutMenuProvider : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menu.item(R.string.faq) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.faqUrl)))
            }
            menu.item(R.string.developer) {
                navigateWithAnim(SettingsRoute.Developer)
            }
            menu.item(R.string.about) {
                navigateWithAnim(SettingsRoute.About)
            }
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            SettingsCatalog.groupTitles.forEach { (group, title) ->
                addCategory(title) {
                    isIconSpaceReserved = false
                    SettingsCatalog.home.filter { it.group == group }.forEach { entry ->
                        addPreference(androidx.preference.Preference(context).apply {
                            key = "home_${entry.id}"
                            isPersistent = false
                            layoutResource = R.layout.preference_settings_entry
                            setTitle(entry.title)
                            setSummary(entry.summary)
                            setIcon(entry.icon)
                            isSingleLineTitle = false
                            setOnPreferenceClickListener {
                                SettingsNavigator.open(requireActivity() as MainActivity, findNavController(), entry.target)
                                true
                            }
                        })
                    }
                }
            }
        }
    }
}
