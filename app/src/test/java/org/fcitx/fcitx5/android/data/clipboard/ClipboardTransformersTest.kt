/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ClipboardTransformersTest {
    private val registry = ClipboardTransformers<Int>()
    private val acquired = mutableListOf<Int>()
    private val released = mutableListOf<Int>()

    private fun register(key: Int, name: String, priority: Int, transform: (String) -> String? = { it + name }) {
        registry.register(key, name, priority, transform) {
            acquired.add(key)
            val release: () -> Unit = { released.add(key) }
            release
        }
    }

    @Test
    fun priorityOrderSurvivesFailuresAndNullReturns() {
        register(1, "B", 10)
        register(2, "A", 10)
        register(3, "X", 20)
        register(4, "broken", 15) { throw SecurityException() }
        register(5, "null", 12) { null }
        val errors = mutableListOf<Exception>()
        assertEquals("0XAB", registry.transform("0") { errors.add(it) })
        assertEquals(SecurityException::class.java, errors.single().javaClass)
    }

    @Test
    fun lateDisconnectDoesNotRemoveNewInstanceWithSameDescription() {
        register(1, "A", 10)
        register(1, "B", 10)
        register(2, "A", 10)
        register(3, "  ", 10)
        assertEquals(listOf(1), acquired)
        registry.remove(1)
        register(2, "A", 20)
        registry.remove(1)
        assertEquals("A", registry.transform("") { throw it })
        registry.clear()
        registry.clear()
        assertEquals(listOf(1, 2), released)
        assertEquals("", registry.transform("") { throw it })
    }

    @Test
    fun failedConnectionDoesNotBlockRegistrationOrLeaveACallback() {
        assertThrows(IllegalStateException::class.java) {
            registry.register(1, "A", 5, { "stale" }) { error("disconnected") }
        }
        register(2, "A", 5)
        assertEquals("A", registry.transform("") { throw it })
    }

    @Test
    fun disconnectDuringTransformDoesNotDiscardOtherFilters() {
        register(1, "A", 5) {
            registry.remove(1)
            it + "A"
        }
        register(2, "B", 1)
        assertEquals("AB", registry.transform("") { throw it })
        assertEquals("B", registry.transform("") { throw it })
        assertEquals(listOf(1), released)
    }
}
