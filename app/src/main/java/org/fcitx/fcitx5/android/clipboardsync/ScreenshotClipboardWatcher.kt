/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager as FcitxClipboardManager

internal class ScreenshotClipboardWatcher(
    private val context: Context,
    private val clipboardManager: ClipboardManager,
    private val onScreenshotClipboardUri: (String) -> Unit
) {
    private companion object {
        const val TAG = "FcitxScreenshotWatcher"
        const val RETRY_DELAY_MS = 1200L
        const val POLL_INTERVAL_MS = 5000L
        const val PREF_HANDLED_SCREENSHOTS = "screenshot_sync_handled_items"
    }

    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private var watch: Job? = null

    fun start() {
        if (watch?.isActive == true || !hasImageReadPermission()) return
        val policy = ScreenshotPolicy(
            System.currentTimeMillis(),
            prefs.getString("download_path", null),
            prefs.getStringSet(PREF_HANDLED_SCREENSHOTS, emptySet()).orEmpty()
        )
        watch = CoroutineScope(Dispatchers.Main.immediate).launch {
            val changes = Channel<Unit>(Channel.CONFLATED)
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    changes.trySend(Unit)
                }
            }
            try {
                context.contentResolver.registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer
                )
                var timeout = POLL_INTERVAL_MS
                while (isActive) {
                    val changed = withTimeoutOrNull(timeout) { changes.receive() } != null
                    if (changed) delay(500L)
                    val candidates = withContext(Dispatchers.IO) { queryScreenshots(policy) }
                    timeout = if (changed && candidates.isEmpty()) RETRY_DELAY_MS else POLL_INTERVAL_MS
                    for (candidate in candidates) {
                        copyScreenshotToClipboard(policy, candidate)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Screenshot watcher stopped: ${e.javaClass.simpleName}")
            } finally {
                changes.close()
                runCatching { context.contentResolver.unregisterContentObserver(observer) }
            }
        }
    }

    fun stop() {
        watch?.cancel()
        watch = null
    }

    private fun queryScreenshots(policy: ScreenshotPolicy): List<ScreenshotCandidate> {
        if (!hasImageReadPermission()) return emptyList()
        val now = System.currentTimeMillis()
        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.IS_PENDING)
            }
        }.toTypedArray()
        val recent = mutableListOf<ScreenshotCandidate>()
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Images.Media.DATE_ADDED} >= ?",
                arrayOf(policy.earliestSecond(now).toString()),
                "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val addedIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val takenIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val bucketIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val pathIndex = cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                val pendingIndex = cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)

                while (cursor.moveToNext() && cursor.position < ScreenshotPolicy.HISTORY_LIMIT) {
                    if (pendingIndex >= 0 && cursor.getInt(pendingIndex) != 0) continue
                    val mimeType = cursor.getString(mimeIndex).orEmpty()
                    if (!mimeType.startsWith("image/")) continue
                    val id = cursor.getLong(idIndex)
                    val added = cursor.getLong(addedIndex)
                    val path = if (pathIndex >= 0) cursor.getString(pathIndex).orEmpty() else ""
                    val accepted = policy.accept(
                        id, cursor.getString(nameIndex).orEmpty(), cursor.getString(bucketIndex).orEmpty(),
                        path, added, cursor.getLong(takenIndex), now
                    )
                    if (!accepted) continue
                    val candidate = ScreenshotCandidate(id, added, mimeType)
                    val readable = runCatching {
                        context.contentResolver.openInputStream(candidate.uri)?.use { it.read() >= 0 }
                    }.getOrNull() == true
                    if (readable) recent.add(candidate)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not query recent screenshots: ${e.javaClass.simpleName}")
        }
        return recent.asReversed()
    }

    private suspend fun copyScreenshotToClipboard(policy: ScreenshotPolicy, candidate: ScreenshotCandidate) {
        try {
            val clip = ClipData("Screenshot", arrayOf(candidate.mimeType), ClipData.Item(candidate.uri))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                clip.description.extras = PersistableBundle().apply {
                    putString(ClipboardMetadata.EXTRA_SOURCE, ClipboardMetadata.SOURCE_SCREENSHOT)
                }
            }
            clipboardManager.setPrimaryClip(clip)
            val handled = policy.markHandled(candidate.id, candidate.addedSeconds)
            prefs.edit().putStringSet(PREF_HANDLED_SCREENSHOTS, handled).apply()
            val uri = candidate.uri.toString()
            onScreenshotClipboardUri(uri)
            withContext(Dispatchers.IO) {
                FcitxClipboardManager.importLocalEntry(text = uri, attachment = true, type = candidate.mimeType)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy screenshot: ${e.javaClass.simpleName}")
        }
    }

    private fun hasImageReadPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private class ScreenshotCandidate(val id: Long, val addedSeconds: Long, val mimeType: String) {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
    }
}
