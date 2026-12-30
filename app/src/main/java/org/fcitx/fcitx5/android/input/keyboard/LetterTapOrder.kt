/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * Reserve order on down, but only dispatch a letter confirmed by performClick.
 * The ordinary single-pointer path doesn't allocate a queue entry.
 */
internal class LetterTapOrder<T : Any>(private val dispatch: (T) -> Unit) {
    private class Pending<T>(val id: Int, var released: T? = null)

    private var first = -1
    private val overlaps = ArrayDeque<Pending<T>>()
    val hasDeferred get() = overlaps.any { it.released != null }

    fun begin(id: Int) {
        if (first == -1) first = id else overlaps.addLast(Pending(id))
    }

    fun click(id: Int, value: T) {
        if (first == id) {
            advance(value)
            return
        }
        val pending = overlaps.lastOrNull { it.id == id && it.released == null }
        // Accessibility clicks and taps which have stopped reserving an order.
        if (pending == null) dispatch(value) else pending.released = value
    }

    fun cancel(id: Int) {
        if (first == id) {
            advance(null)
        } else {
            val index = overlaps.indexOfLast { it.id == id && it.released == null }
            if (index != -1) overlaps.removeAt(index)
        }
    }

    private fun advance(value: T?) {
        first = -1
        if (value != null) dispatch(value)
        while (overlaps.isNotEmpty()) {
            val next = overlaps.removeFirst()
            val letter = next.released
            if (letter == null) {
                first = next.id
                return
            }
            dispatch(letter)
        }
    }

    // A sustained hold must not block other fingers indefinitely.
    fun flushReleased() {
        while (true) {
            val index = overlaps.indexOfFirst { it.released != null }
            if (index < 0) return
            dispatch(checkNotNull(overlaps.removeAt(index).released))
        }
    }

    fun clear() {
        first = -1
        overlaps.clear()
    }
}
