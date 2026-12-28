/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.common.clearurls.ClearUrlsPluginRuntime
import org.fcitx.fcitx5.android.common.clearurls.ClearUrlsRuleFilter
import timber.log.Timber

/** Load the installed plugin's data in the host so both package variants use the same rules. */
internal object HostClipboardFilter {
    @Volatile
    private var filter: ClearUrlsRuleFilter? = null

    fun owns(packageName: String) = packageName == ClearUrlsPluginRuntime.CURRENT_PACKAGE ||
        packageName == ClearUrlsPluginRuntime.CURRENT_PACKAGE + ".debug"

    fun replace(rules: ClearUrlsRuleFilter?) {
        filter = rules
    }

    fun transform(text: String): String {
        val active = filter ?: return text
        return try {
            active.transform(text)
        } catch (e: Exception) {
            Timber.w("Clipboard URL filter unavailable (%s)", e.javaClass.simpleName)
            text
        }
    }
}
