/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceCloudAudioBufferTest {
    @Test
    fun capsAtSixtySecondsAndPreservesPrefixIncludingPreroll() {
        val buffer = VoiceCloudAudioBuffer()
        val preroll = ByteArray(16_000 * 2) { 1 }
        buffer.append(preroll, 0, preroll.size)
        val rest = ByteArray(VoiceCloudAudioBuffer.MAX_BYTES) { 2 }
        buffer.append(rest, 0, rest.size)
        assertTrue(buffer.full)
        buffer.append(byteArrayOf(3, 3), 0, 2)
        val result = buffer.take()
        assertEquals(VoiceCloudAudioBuffer.MAX_BYTES, result.size)
        assertTrue(result.take(preroll.size).all { it == 1.toByte() })
        assertTrue(result.drop(preroll.size).all { it == 2.toByte() })
        assertFalse(buffer.full)
    }

    @Test
    fun honorsOffsetAndCanResetForANewSession() {
        val buffer = VoiceCloudAudioBuffer()
        buffer.append(byteArrayOf(9, 1, 2, 9), 1, 2)
        assertArrayEquals(byteArrayOf(1, 2), buffer.take())
        assertArrayEquals(byteArrayOf(), buffer.take())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPartialPcm16Samples() {
        VoiceCloudAudioBuffer().append(byteArrayOf(1), 0, 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfBoundsWithoutIntegerOverflow() {
        VoiceCloudAudioBuffer().append(byteArrayOf(1, 2), Int.MAX_VALUE, 2)
    }
}
