/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

// Single-use. The capture worker owns the recorder until shutdown takes over.
class VoiceInputAudioCapture(
    private val context: Context,
    private val config: Config = Config(),
    private val onPcm: (ByteArray, Int, Int, Long) -> Unit,
    private val onLevel: ((Int) -> Unit)? = null,
    private val onTerminated: (String?) -> Unit,
) {
    data class Config(
        val sampleRate: Int = DEFAULT_SAMPLE_RATE,
        val bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE,
        val channels: Int = DEFAULT_CHANNELS,
    )

    companion object {
        const val DEFAULT_SAMPLE_RATE = 16000
        const val DEFAULT_BITS_PER_SAMPLE = 16
        const val DEFAULT_CHANNELS = 1

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }

    private val loop = CaptureLoop()
    private val cleaning = AtomicBoolean()
    @Volatile private var recorder: AudioRecord? = null
    private val worker = thread(start = false, name = "voice-input-capture", isDaemon = true) {
        val reason = try {
            record()
        } catch (e: Exception) {
            Timber.w(e, "capture failed")
            context.getString(R.string.voice_error_audio_start_failed, e.message)
        }
        try {
            onTerminated(if (loop.stopped) null else reason)
        } finally {
            stop()
        }
    }

    fun start() = worker.start()

    private fun record(): String? {
        if (!hasPermission(context)) return context.getString(R.string.voice_error_no_permission)
        val minBuf = AudioRecord.getMinBufferSize(
            config.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return context.getString(R.string.voice_error_audio_minbuf, minBuf)
        // At 16 kHz mono PCM16, 100 ms is 3,200 bytes. Four blocks take 12,800 bytes.
        val chunkBytes = config.sampleRate / 10 * config.bitsPerSample / 8 * config.channels
        if (loop.stopped) return null
        val rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(config.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf * 2, chunkBytes * 4))
            .build()
        recorder = rec
        if (rec.state != AudioRecord.STATE_INITIALIZED) return context.getString(R.string.voice_error_audio_not_init)
        if (loop.stopped) return null
        rec.startRecording()
        check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val buf = ByteArray(chunkBytes)
        val startedAt = SystemClock.elapsedRealtime()
        return loop.run({ rec.read(buf, 0, chunkBytes) }, Thread::sleep) { read ->
            onPcm(buf, 0, read, SystemClock.elapsedRealtime() - startedAt)
            if (!loop.stopped) onLevel?.invoke(rmsOf(buf, read))
        }
    }

    fun stop() {
        loop.stop()
        if (!cleaning.compareAndSet(false, true)) return
        thread(name = "voice-input-release", isDaemon = true) {
            // Unblock a pending read. Construction may still be underway, so
            // fetch the recorder again after joining before releasing it.
            runCatching { recorder?.stop() }.onFailure { Timber.w(it, "capture stop") }
            worker.join()
            runCatching { recorder?.release() }.onFailure { Timber.w(it, "capture release") }
            recorder = null
        }
    }

    private fun rmsOf(buf: ByteArray, len: Int): Int {
        if (len < 2) return 0
        val count = len / 2
        var sumSq = 0.0
        var i = 0
        while (i < len - 1) {
            val lo = buf[i].toInt() and 0xff
            val hi = buf[i + 1].toInt()
            val s = (hi shl 8) or lo
            sumSq += (s * s).toDouble()
            i += 2
        }
        return Math.sqrt(sumSq / count).toInt().coerceIn(0, 32767)
    }
}
