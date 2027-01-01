/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2027 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.Keep
import org.fcitx.fcitx5.android.clipboardsync.ScreenshotClipboardWatcher
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.clipboardManager
import org.fcitx.fcitx5.android.utils.userManager

internal class LocalScreenshotClipboard(context: Context) {
    private val context = context.applicationContext
    private val clipboard = AppPrefs.getInstance().clipboard
    private val prefs = clipboard.captureScreenshots.sharedPreferences
    private var watcher: ScreenshotClipboardWatcher? = null
    private var started = false

    @Keep
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == clipboard.captureScreenshots.key || key == clipboard.clipboardListening.key) {
            watcher?.stop()
            refresh()
        } else if (key == "download_path") {
            watcher?.stop()
            refresh()
        }
    }

    fun start() {
        if (started) return
        started = true
        prefs.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }

    fun refresh() {
        if (!started) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !context.userManager.isUserUnlocked) return
        if (clipboard.clipboardListening.getValue() && clipboard.captureScreenshots.getValue()) {
            val current = watcher ?: ScreenshotClipboardWatcher(
                context,
                context.clipboardManager,
                onScreenshotClipboardUri = {},
                copyToSystemClipboard = false
            ).also { watcher = it }
            current.start()
        } else {
            watcher?.stop()
        }
    }

    fun stop() {
        started = false
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        watcher?.stop()
    }
}
