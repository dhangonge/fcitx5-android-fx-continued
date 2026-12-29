/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Process
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.common.ipc.IClipboardEntryTransformer
import org.fcitx.fcitx5.android.common.ipc.IFcitxRemoteService
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.core.reloadPinyinDict
import org.fcitx.fcitx5.android.core.reloadQuickPhrase
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContent
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardOrigin
import org.fcitx.fcitx5.android.data.clipboard.ClipboardTransformers
import org.fcitx.fcitx5.android.utils.Const
import timber.log.Timber

class FcitxRemoteService : Service() {

    private val clipboardTransformers = ClipboardTransformers<IBinder>()
    private val transform: (String) -> String = { text ->
        clipboardTransformers.transform(text) { error ->
            Timber.w("Clipboard transformer failed (%s)", error.javaClass.simpleName)
        }
    }

    // onBind runs on the service's own thread. Check the actual caller on each transaction.
    private fun checkCaller() {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return
        val packages = packageManager.getPackagesForUid(uid)
        if (packages.isNullOrEmpty() || !packages.all(DataManager::isPluginAllowed)) {
            throw SecurityException("IPC caller not allowed by plugin policy")
        }
    }

    private val binder = object : IFcitxRemoteService.Stub() {
        override fun getVersionName(): String {
            checkCaller()
            return Const.versionName
        }

        override fun getPid(): Int {
            checkCaller()
            return Process.myPid()
        }

        override fun getLoadedPlugins(): MutableMap<String, String> {
            checkCaller()
            return DataManager.getLoadedPlugins().associateTo(mutableMapOf()) { it.packageName to it.versionName }
        }

        override fun restartFcitx() {
            checkCaller()
            FcitxDaemon.restartFcitx()
        }

        override fun registerClipboardEntryTransformer(transformer: IClipboardEntryTransformer) {
            checkCaller()
            val token = transformer.asBinder()
            try {
                val description = transformer.description ?: return
                clipboardTransformers.register(token, description, transformer.priority, transformer::transform) {
                    val death = IBinder.DeathRecipient { clipboardTransformers.remove(token) }
                    token.linkToDeath(death, 0)
                    val release: () -> Unit = { runCatching { token.unlinkToDeath(death, 0) } }
                    release
                }
            } catch (e: Exception) {
                Timber.w("Cannot register clipboard plugin (%s)", e.javaClass.simpleName)
            }
        }

        override fun unregisterClipboardEntryTransformer(transformer: IClipboardEntryTransformer) {
            checkCaller()
            clipboardTransformers.remove(transformer.asBinder())
        }

        override fun importRemoteClipboardEntry(
            text: String,
            originalText: String,
            originalRootUri: String,
            type: String,
            timestamp: Long,
            sensitive: Boolean
        ) {
            checkCaller()
            // The IPC sender supplies the original local URI only for downloaded files.
            val attachment = text == originalText && ClipboardContent.isDocumentUri(text)
            val origin = ClipboardOrigin(remote = true, sensitive = sensitive)
            val filteredText = if (attachment) text else origin.transform(text, null)
            runBlocking {
                ClipboardManager.importRemoteEntry(
                    text = filteredText,
                    attachment = attachment,
                    originalText = when {
                        originalText.isNotEmpty() -> originalText
                        filteredText != text -> text
                        else -> ""
                    },
                    originalRootUri = originalRootUri,
                    type = type,
                    timestamp = timestamp,
                    sensitive = sensitive,
                    notifyListeners = false
                )
            }
        }

        override fun reloadPinyinDict() {
            checkCaller()
            FcitxDaemon.getFirstConnectionOrNull()?.runIfReady { reloadPinyinDict() }
        }

        override fun reloadQuickPhrase() {
            checkCaller()
            FcitxDaemon.getFirstConnectionOrNull()?.runIfReady { reloadQuickPhrase() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ClipboardManager.transformer = transform
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        if (ClipboardManager.transformer === transform) ClipboardManager.transformer = null
        clipboardTransformers.clear()
        super.onDestroy()
    }
}
