/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import java.io.ByteArrayOutputStream

internal class VoiceCloudAudioBuffer {
    private val output = ByteArrayOutputStream()
    val full: Boolean get() = output.size() == MAX_BYTES

    fun append(pcm: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset <= pcm.size - length && length % 2 == 0)
        output.write(pcm, offset, minOf(length, MAX_BYTES - output.size()))
    }

    fun take(): ByteArray = output.toByteArray().also { output.reset() }

    companion object {
        const val MAX_BYTES = 16_000 * 2 * 60
    }
}
