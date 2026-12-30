/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.junit.Assert.assertEquals

internal fun withEngine(timeoutMs: Long = 240000, block: suspend FcitxAPI.() -> Unit) = runBlocking {
    val client = "input-replay"
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    try {
        withTimeout(timeoutMs) {
            FcitxDaemon.connect(client).runOnReady {
                val enabled = enabledIme().map { it.uniqueName }
                val uid = Process.myUid()
                setEnabledIme(arrayOf("pinyin", "shuangpin"))
                activate(uid, context.packageName)
                setCapFlags(CapabilityFlags.DefaultFlags)
                focus(true)
                activateIme("pinyin")
                assertEquals("pinyin", currentIme().uniqueName)
                setCandidatePagingMode(1)
                val saved = getAddonConfig("pinyin")["cfg"]
                try {
                    block()
                } finally {
                    reset()
                    setAddonConfig("pinyin", saved)
                    focus(false)
                    deactivate(uid)
                    setEnabledIme(enabled.toTypedArray())
                }
            }
        }
    } finally {
        FcitxDaemon.disconnect(client)
    }
}
