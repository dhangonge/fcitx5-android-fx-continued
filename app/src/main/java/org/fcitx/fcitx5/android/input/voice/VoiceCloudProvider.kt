/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.*
import org.fcitx.fcitx5.android.common.ipc.IVoiceInputCallback
import org.fcitx.fcitx5.android.common.ipc.IVoiceInputProvider
import org.fcitx.fcitx5.android.common.ipc.VoiceInputIpc
import org.fcitx.fcitx5.android.input.voice.cloud.*

class VoiceCloudProvider(context: Context) : IVoiceInputProvider.Stub() {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Any()
    private var generation = 0L
    private var callback: IVoiceInputCallback? = null
    private var endpoint: CloudEndpoint? = null
    private var audio = VoiceCloudAudioBuffer()
    private var ended = false
    private var job: Job? = null

    // Availability checks run from UI discovery; secret storage is opened only at start.
    override fun isAvailable() = true
    override fun getPreferredConfig() = Bundle().apply {
        putInt(VoiceInputIpc.ConfigKeys.SAMPLE_RATE, 16000)
        putInt(VoiceInputIpc.ConfigKeys.BITS_PER_SAMPLE, 16)
        putInt(VoiceInputIpc.ConfigKeys.CHANNELS, 1)
        putLong(VoiceInputIpc.ConfigKeys.SILENCE_MS, 60000L)
    }
    override fun configure(params: Bundle) = Unit
    override fun startSession(cb: IVoiceInputCallback) {
        stopSession()
        val token = synchronized(lock) { callback = cb; generation }
        job = scope.launch {
            val config = withContext(Dispatchers.IO) {
                runCatching { VoiceCloudStore.read(context, CloudService.ASR) }.getOrNull()
            }
            synchronized(lock) {
                if (token != generation) return@launch
                if (config?.enabled != true) {
                    callback = null
                    cb.onError(VoiceInputIpc.ErrorCodes.UNKNOWN, context.getString(org.fcitx.fcitx5.android.R.string.voice_cloud_unconfigured))
                } else {
                    endpoint = config
                    cb.onReady()
                }
            }
        }
    }
    val audioLimitReached: Boolean get() = synchronized(lock) { audio.full }

    override fun feedAudio(pcm: ByteArray, offset: Int, len: Int, ptsMs: Long) {
        synchronized(lock) {
            if (callback == null || ended) return
            try {
                audio.append(pcm, offset, len)
            } catch (_: IllegalArgumentException) {
                ended = true
                val cb = callback
                callback = null
                audio = VoiceCloudAudioBuffer()
                scope.launch { cb?.onError(VoiceInputIpc.ErrorCodes.INVALID_AUDIO, context.getString(org.fcitx.fcitx5.android.R.string.voice_cloud_audio_limit)) }
                return
            }
        }
    }
    override fun endStream() {
        val request = synchronized(lock) {
            if (ended) return
            ended = true
            val cb = callback ?: return
            val config = endpoint ?: return
            Triple(generation, cb, config) to audio.take()
        }
        synchronized(lock) {
            if (request.first.first != generation) { request.second.fill(0); return }
            job = scope.launch {
                val (token, cb, config) = request.first
                try {
                    if (synchronized(lock) { token != generation }) return@launch
                    val text = withContext(Dispatchers.IO) { VoiceCloudClient.transcribe(config, request.second) }
                    synchronized(lock) {
                        if (token != generation) return@launch
                        cb.onSegmentFinal(text)
                        cb.onSessionEnded()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    synchronized(lock) {
                        if (token == generation) cb.onError(VoiceInputIpc.ErrorCodes.UNKNOWN, errorMessage(e))
                    }
                } finally {
                    request.second.fill(0)
                }
            }
        }
    }

    private fun errorMessage(error: Exception): String {
        val resource = when ((error as? VoiceCloudException)?.reason) {
            VoiceCloudException.Reason.INVALID_ENDPOINT -> org.fcitx.fcitx5.android.R.string.voice_cloud_invalid_endpoint
            VoiceCloudException.Reason.DISABLED -> org.fcitx.fcitx5.android.R.string.voice_cloud_unconfigured
            VoiceCloudException.Reason.UNAUTHORIZED -> org.fcitx.fcitx5.android.R.string.voice_cloud_unauthorized
            VoiceCloudException.Reason.RATE_LIMITED -> org.fcitx.fcitx5.android.R.string.voice_cloud_rate_limited
            VoiceCloudException.Reason.TIMEOUT -> org.fcitx.fcitx5.android.R.string.voice_cloud_timeout
            VoiceCloudException.Reason.NETWORK -> org.fcitx.fcitx5.android.R.string.voice_cloud_network
            VoiceCloudException.Reason.EMPTY_RESPONSE -> org.fcitx.fcitx5.android.R.string.voice_cloud_empty_response
            VoiceCloudException.Reason.INVALID_RESPONSE -> org.fcitx.fcitx5.android.R.string.voice_cloud_invalid_response
            VoiceCloudException.Reason.HTTP -> org.fcitx.fcitx5.android.R.string.voice_cloud_http
            else -> org.fcitx.fcitx5.android.R.string.voice_cloud_failed
        }
        return context.getString(resource)
    }

    override fun cancelSession() = stopSession()
    override fun stopSession() {
        synchronized(lock) {
            generation++
            job?.cancel()
            job = null
            callback = null
            endpoint = null
            audio = VoiceCloudAudioBuffer()
            ended = false
        }
    }
}
