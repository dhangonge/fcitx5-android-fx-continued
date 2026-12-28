/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.plugin.clipboard_filter

import android.util.Log
import org.fcitx.fcitx5.android.common.FcitxPluginService
import org.fcitx.fcitx5.android.common.clearurls.ClearUrlsRuleFilter
import org.fcitx.fcitx5.android.common.ipc.FcitxRemoteConnection
import org.fcitx.fcitx5.android.common.ipc.IClipboardEntryTransformer
import org.fcitx.fcitx5.android.common.ipc.bindFcitxRemoteService

/** For hosts using the original plugin IPC. New hosts load the same rules directly. */
class MainService : FcitxPluginService() {

    private var connection: FcitxRemoteConnection? = null
    private var generation = 0
    private var rules: ClearUrlsRuleFilter? = null

    private val transformer = object : IClipboardEntryTransformer.Stub() {
        override fun getPriority(): Int = 100

        override fun transform(clipboardText: String): String = try {
            rules?.transform(clipboardText) ?: clipboardText
        } catch (e: Exception) {
            Log.w(TAG, "Skipping URL filter (${e.javaClass.simpleName})")
            clipboardText
        }

        override fun getDescription(): String = "ClearURLs"
    }

    override fun onCreate() {
        super.onCreate()
        try {
            rules = ClearUrlsRuleFilter.fromAssets(assets)
        } catch (e: Exception) {
            Log.w(TAG, "Cannot load clipboard rules (${e.javaClass.simpleName})")
        }
    }

    override fun start() {
        if (rules == null || connection != null) return
        val current = ++generation
        try {
            connection = bindFcitxRemoteService(BuildConfig.MAIN_APPLICATION_ID) { service ->
                if (generation != current) return@bindFcitxRemoteService
                try {
                    service.registerClipboardEntryTransformer(transformer)
                } catch (e: Exception) {
                    Log.w(TAG, "Cannot register clipboard filter (${e.javaClass.simpleName})")
                    stop()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot connect to input method (${e.javaClass.simpleName})")
        }
    }

    override fun stop() {
        val active = connection ?: return
        ++generation
        connection = null
        runCatching { active.remoteService?.unregisterClipboardEntryTransformer(transformer) }
        runCatching { unbindService(active) }
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ClearURLsService"
    }
}
