/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.utils.appContext

class MainViewModel : ViewModel() {
    private val appLabel = AppUtil.appLabel(appContext)

    enum class ButtonMode { NONE, EDIT, DELETE }

    val toolbarTitle = MutableLiveData(appLabel)

    // Compatibility for existing pages: controls M3 surface lift, never a toolbar shadow.
    val toolbarShadow = MutableLiveData(true)

    var toolbarDestinationGeneration = 0L
        private set

    val toolbarButton = MutableLiveData(ButtonMode.NONE)

    val fcitx: FcitxConnection = FcitxDaemon.connect(javaClass.name)

    fun beginToolbarDestination(title: String) {
        toolbarDestinationGeneration++
        toolbarTitle.value = title
    }

    fun setToolbarTitle(title: String, generation: Long = toolbarDestinationGeneration) {
        if (generation == toolbarDestinationGeneration) toolbarTitle.value = title
    }

    fun enableToolbarShadow() {
        toolbarShadow.value = true
    }

    fun disableToolbarShadow() {
        toolbarShadow.value = false
    }

    fun disableToolbarEditButton() {
        toolbarButton.value = ButtonMode.NONE
    }

    override fun onCleared() {
        FcitxDaemon.disconnect(javaClass.name)
    }
}
