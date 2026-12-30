/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeReplayTest {
    @Test
    fun rimeOwnsItsPreeditAndCandidatePages() = withEngine {
        assertTrue("Rime plugin not loaded", availableIme().any { it.uniqueName == "rime" })
        setEnabledIme(arrayOf("pinyin", "shuangpin", "rime"))
        activateIme("rime")
        assertEquals("rime", currentIme().uniqueName)
        try {
            // Initial deployment of the packaged Luna Pinyin schema is asynchronous.
            withTimeout(120000) {
                do {
                    delay(500)
                    reset()
                    sendKey('s')
                } while (getCandidates(0, 1).isEmpty())
            }
            val stale = getCandidates(0, 1).single()
            for (c in "hi") {
                val tap = FcitxKeyAction(c.toString())
                assertFalse(sendPinyinTap(tap.act, tap.code, 1, 9L) { true })
            }
            assertEquals(0, inputPanelCached.editRevision)
            assertFalse(movePanelCursor(0, 1) { true })
            assertFalse(selectVisible(0, stale.token, 9L) { true })
            val original = getCandidates(0, 10)
            assertTrue("Missing second Rime page", original.size >= 10)
            val next = coroutineScope {
                val page = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5000) {
                        eventFlow.filterIsInstance<FcitxEvent.PagedCandidateEvent>()
                            .first { it.data.swipeRequestId == 81 }.data
                    }
                }
                offsetCandidatePage(1, 81)
                page.await()
            }
            assertTrue(next.hasPrev && next.bulk)
            assertEquals(original[5].text, next.candidates.first().text)
            assertFalse(selectVisible(0, original[0].token, 9L) { true })
            val expanded = getCandidates(0, 1).first()
            assertEquals(original[0].text, expanded.text)
            assertTrue(expanded.token < 0)
            assertTrue(getCandidateActions(0, expanded.token).isNotEmpty())
            coroutineScope {
                val commit = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5000) { eventFlow.filterIsInstance<FcitxEvent.CommitStringEvent>().first() }
                }
                assertTrue(selectVisible(0, expanded.token, 9L) { true })
                assertEquals(expanded.text, commit.await().data.text)
            }
            assertFalse(selectVisible(0, expanded.token, 9L) { true })
            Log.i("InputReplay", "Rime kept its own preedit and selected a global candidate after paging")
        } finally {
            reset()
            activateIme("pinyin")
        }
    }
}
