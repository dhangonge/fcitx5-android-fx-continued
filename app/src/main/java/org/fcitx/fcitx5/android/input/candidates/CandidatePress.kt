/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.CandidateWord

internal data class CandidateTarget(val session: Long, val index: Int, val word: CandidateWord) {
    val valid get() = index >= 0 && word.token != 0L
}

internal class CandidatePress {
    private var tracking = false
    private var down: CandidateTarget? = null

    fun begin(target: CandidateTarget?) {
        tracking = true
        down = target?.takeIf { it.valid }
    }

    fun invalidate() {
        down = null
    }

    fun finish() {
        tracking = false
        down = null
    }

    fun take(current: CandidateTarget?): CandidateTarget? {
        // Accessibility clicks have no touch sequence. They still need engine validation.
        if (!tracking) return current?.takeIf { it.valid }
        val original = down
        down = null
        return original?.takeIf { it == current }
    }
}
