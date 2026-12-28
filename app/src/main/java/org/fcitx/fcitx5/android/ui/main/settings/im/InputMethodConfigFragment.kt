/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.preference.PreferenceScreen
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.ui.main.settings.FcitxPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

class InputMethodConfigFragment : FcitxPreferenceFragment() {
    val args by lazyRoute<SettingsRoute.InputMethodConfig>()

    private var model = PinyinModelStatus.Ready

    override suspend fun obtainConfig(fcitx: FcitxAPI): RawConfig {
        if (PinyinModelStatus.appliesTo(args.uniqueName)) model = PinyinModelStatus.read()
        return fcitx.getImConfig(args.uniqueName)
    }

    override fun customizeScreen(screen: PreferenceScreen) {
        val title = when (model) {
            PinyinModelStatus.Ready -> return
            PinyinModelStatus.MissingModel -> R.string.pinyin_missing_model
            PinyinModelStatus.MissingPredictions -> R.string.pinyin_missing_predictions
        }
        screen.addPreference(
            title, R.string.pinyin_model_summary, icon = R.drawable.ic_baseline_info_24,
            onClick = { showModelHelp(title) }
        ).order = -1
    }

    private fun showModelHelp(title: Int) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(R.string.pinyin_model_help)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.plugins) { _, _ -> navigateWithAnim(SettingsRoute.Plugin) }
            .setPositiveButton(R.string.pinyin_model_releases) { _, _ ->
                val url = "${Const.githubRepo}/releases"
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(requireContext(), url, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    override suspend fun saveConfig(fcitx: FcitxAPI, newConfig: RawConfig) {
        fcitx.setImConfig(args.uniqueName, newConfig)
    }
}
