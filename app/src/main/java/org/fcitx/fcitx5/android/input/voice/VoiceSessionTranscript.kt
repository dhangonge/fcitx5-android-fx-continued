/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal class VoiceSessionTranscript {
    private val segments = StringBuilder()
    private var ended = false
    val text: String get() = segments.toString()

    fun append(segment: String) {
        if (!ended) segments.append(segment)
    }

    data class Result(val text: String, val fallback: Boolean)

    suspend fun finish(timeoutMs: Long = 8_000L, correct: (suspend (String) -> String)?): Result? {
        if (ended) return null
        ended = true
        val original = text
        if (correct == null || original.isBlank()) return Result(original, false)
        return try {
            val corrected = withTimeoutOrNull(timeoutMs) { correct(original) }?.takeIf { it.isNotBlank() }
            Result(corrected ?: original, corrected == null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result(original, true)
        }
    }
}
