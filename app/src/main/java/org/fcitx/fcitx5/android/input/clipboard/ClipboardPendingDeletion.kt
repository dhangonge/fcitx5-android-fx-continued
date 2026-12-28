/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

/** The most recent undo bar owns all outstanding IDs until it is replaced or consumed. */
internal class ClipboardPendingDeletion<T : Any> {
    private val ids = linkedSetOf<Int>()
    var owner: T? = null
        private set

    fun append(batch: Collection<Int>): Int {
        ids.addAll(batch)
        return ids.size
    }

    fun attach(token: T) {
        owner = token
    }

    fun take(token: T? = owner): List<Int> {
        if (token !== owner) return emptyList()
        owner = null
        return ids.toList().also { ids.clear() }
    }
}
