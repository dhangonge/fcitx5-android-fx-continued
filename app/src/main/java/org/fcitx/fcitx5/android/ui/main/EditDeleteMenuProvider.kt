/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.appcompat.widget.Toolbar
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.BaseDynamicListUi
import org.fcitx.fcitx5.android.ui.main.MainViewModel.ButtonMode
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsToolbar
import org.fcitx.fcitx5.android.utils.item
import splitties.resources.styledColor

internal fun Fragment.bindEditDeleteMenu(viewModel: MainViewModel, ui: BaseDynamicListUi<*>) {
    val toolbar = settingsToolbar
    viewModel.toolbarButton.value = if (ui.entries.isNotEmpty()) ButtonMode.EDIT else ButtonMode.NONE
    toolbar.addMenuProvider(
        EditDeleteMenuProvider(
            buttonMode = viewModel.toolbarButton,
            editButtonAction = { ui.enterMultiSelect(requireActivity().onBackPressedDispatcher) },
            deleteButtonAction = {
                ui.deleteSelected()
                ui.exitMultiSelect()
            },
            menuHost = toolbar,
            lifecycleOwner = viewLifecycleOwner
        ),
        viewLifecycleOwner
    )
}

private class EditDeleteMenuProvider(
    private val buttonMode: LiveData<ButtonMode>,
    private val editButtonAction: () -> Unit,
    private val deleteButtonAction: () -> Unit,
    menuHost: Toolbar,
    lifecycleOwner: LifecycleOwner,
) : MenuProvider {

    private val tint = menuHost.context.styledColor(android.R.attr.colorControlNormal)

    init {
        buttonMode.observe(lifecycleOwner) { menuHost.invalidateMenu() }
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        when (buttonMode.value) {
            ButtonMode.EDIT -> {
                menu.item(R.string.edit, R.drawable.ic_baseline_edit_24, tint, true) {
                    editButtonAction()
                }
            }
            ButtonMode.DELETE -> {
                menu.item(R.string.delete, R.drawable.ic_baseline_delete_24, tint, true) {
                    deleteButtonAction()
                }
            }
            ButtonMode.NONE, null -> { /* no buttons */ }
        }
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
}