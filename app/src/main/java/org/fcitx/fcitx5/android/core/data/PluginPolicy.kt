/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core.data

internal object PluginPolicy {
    private const val BUILTIN_PREFIX = "org.fcitx.fcitx5.android"

    fun allows(packageName: String, sameSignature: Boolean, allowThirdParty: Boolean, prefixes: Set<String>): Boolean {
        if (sameSignature) return true
        if (!allowThirdParty) return false
        fun matches(prefix: String): Boolean {
            val root = prefix.trim().removeSuffix(".")
            return root.isNotEmpty() && (packageName == root || packageName.startsWith("$root."))
        }
        return matches(BUILTIN_PREFIX) || prefixes.any(::matches)
    }
}
