/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.SoundPool
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.queryFileName
import timber.log.Timber
import java.io.File

internal object KeySounds {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store: KeySoundStore?
        get() = appContext.getExternalFilesDir(null)?.let { KeySoundStore(File(it, "key_sounds")) }

    private class Sample(val pool: SoundPool, val id: Int)
    private var active: Sample? = null
    private var requested = ""
    private var loading: Job? = null

    suspend fun names() = withContext(Dispatchers.IO) { store?.names().orEmpty() }

    suspend fun remove(name: String) = withContext(Dispatchers.IO) { store?.file(name)?.delete() == true }

    suspend fun import(uri: Uri) = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val name = resolver.queryFileName(uri).orEmpty()
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            requireNotNull(store).import(name, input) { file ->
                // Verify playback before making a new choice visible. A failed import
                // must neither overwrite a namesake nor deactivate a working sound.
                decode(file, keep = false)
            }
        }
    }

    // Only publish and play on the main thread. Decode and file checks stay off the key path.
    fun select(name: String) {
        if (requested == name && (name.isEmpty() || active != null || loading?.isActive == true)) return
        requested = name
        loading?.cancel()
        active?.pool?.release()
        active = null
        if (name.isEmpty()) return
        loading = scope.launch(Dispatchers.IO) {
            try {
                val file = store?.file(name) ?: return@launch
                decode(file, keep = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("Could not load key sound: %s", e.javaClass.simpleName)
            }
        }
    }

    fun play(name: String, volume: Int): Boolean {
        if (name != requested) return false
        val sample = active ?: return false
        val gain = if (volume == 0) 1f else volume.coerceIn(1, 100) / 100f
        return sample.pool.play(sample.id, gain, gain, 1, 0, 1f) != 0
    }

    private suspend fun decode(file: File, keep: Boolean): Boolean {
        if (file.length() !in 1L..KeySoundStore.MAX_BYTES.toLong()) return false
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(file.path)
            val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: return false
            if (duration !in 1..KeySoundStore.MAX_DURATION_MS ||
                metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            ) return false
        } finally {
            metadata.release()
        }
        val pool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .build()
        var published = false
        try {
            val loaded = CompletableDeferred<Int>()
            pool.setOnLoadCompleteListener { _, id, status -> loaded.complete(if (status == 0) id else 0) }
            val id = pool.load(file.path, 1)
            if (id == 0 || withTimeoutOrNull(5000) { loaded.await() } != id) return false
            if (keep) withContext(Dispatchers.Main.immediate) {
                active = Sample(pool, id)
                published = true
            }
            return true
        } finally {
            if (!published) pool.release()
        }
    }
}
