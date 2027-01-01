/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2027 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.app.ActivityManager
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.text.InputType
import android.util.Log
import android.view.inspector.WindowInspector
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.core.view.allViews
import androidx.navigation.fragment.NavHostFragment
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.clipboardsync.ScreenshotClipboardWatcher
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputView
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.behavior.ClipboardSettingsFragment
import org.fcitx.fcitx5.android.utils.clipboardManager
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Uses only synthetic MediaStore images, on the isolated keyboard test installation. */
@RequiresApi(29)
class ScreenshotClipboardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun upgradesKeepScreenshotOptInAndExplicitLocalChoices() {
        assumeIsolated()
        val prefs = context.getSharedPreferences("screenshot-migration-test", Context.MODE_PRIVATE)
        val localKey = "clipboard_capture_screenshots"
        try {
            for ((legacy, local, expected) in listOf(
                Triple(false, null, false), Triple(true, null, true),
                Triple(true, false, false), Triple(false, true, true)
            )) {
                prefs.edit().clear().putBoolean("screenshot_sync", legacy)
                    .putBoolean("quick_sync", false).apply {
                        if (local != null) putBoolean(localKey, local)
                    }.commit()
                val migrated = AppPrefs(prefs).clipboard
                assertEquals(expected, migrated.captureScreenshots.getValue())
                assertEquals(expected, AppPrefs(prefs).clipboard.captureScreenshots.getValue())
                assertEquals(legacy, prefs.getBoolean("screenshot_sync", false))
                assertFalse(prefs.getBoolean("quick_sync", true))
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun collectWithoutSyncAndMergeWithLegacyWatcher() = runBlocking {
        assumeIsolated()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        assertFalse("This fixture must never start remote sync", prefs.getBoolean("quick_sync", false))
        assertFalse(prefs.getBoolean("screenshot_sync", false))
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, ScreenshotClipboardWatcher.imageReadPermission()
        )
        val component = context.packageName + "/org.fcitx.fcitx5.android.input.FcitxInputMethodService"
        assertEquals(component, shell("settings get secure default_input_method").trim())
        val clipboard = AppPrefs.getInstance().clipboard
        val previous = prefs.all
        val token = "fcitx${System.currentTimeMillis()}"
        val savedImages = mutableListOf<android.net.Uri>()
        val callbacks = CopyOnWriteArrayList<String>()
        val legacy = ScreenshotClipboardWatcher(context, context.clipboardManager, { callbacks.add(it) })
        var activity: ComponentActivity? = null
        suspend fun rows(tag: String) = ClipboardManager.search(
            "${token}_$tag", ClipboardCategory.Media
        ).entries
        suspend fun awaitRows(tag: String): List<ClipboardEntry> {
            val entries = withTimeoutOrNull(10000) {
                var found = rows(tag)
                while (found.isEmpty()) {
                    delay(100)
                    found = rows(tag)
                }
                found
            }
            return requireNotNull(entries) { "Screenshot did not enter local history: $tag" }
        }
        suspend fun image(tag: String): android.net.Uri {
            // Plain bitmaps have no capture metadata. MediaStore clears a supplied DATE_TAKEN
            // during scanning, so use its real second-resolution insertion time after startup.
            delay(1020L - System.currentTimeMillis() % 1000L)
            val resolver = context.contentResolver
            val name = "Screenshot_${token}_$tag.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots/")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            savedImages.add(uri)
            val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
            try {
                requireNotNull(resolver.openOutputStream(uri)).use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null)
            Log.i("InputReplay", "Published synthetic screenshot stage=$tag")
            return uri
        }
        try {
            withContext(Dispatchers.Main) {
                clipboard.captureScreenshots.setValue(false)
                clipboard.clipboardListening.setValue(true)
                clipboard.clipboardHistoryLimitMedia.setValue(100)
            }
            verifySettingsSwitch()
            activity = showKeyboard()
            image("before")
            withContext(Dispatchers.Main) {
                context.clipboardManager.setPrimaryClip(ClipData.newPlainText("fixture", token))
                assertEquals(token, context.clipboardManager.primaryClip?.getItemAt(0)?.text?.toString())
                clipboard.captureScreenshots.setValue(true)
            }
            image("local")
            val local = awaitRows("local").single()
            assertTrue(local.isImage())
            assertEquals(ClipboardEntry.SOURCE_LOCAL, local.source)
            assertTrue(rows("before").isEmpty())
            withContext(Dispatchers.Main) {
                assertEquals(token, context.clipboardManager.primaryClip?.getItemAt(0)?.text?.toString())
            }
            @Suppress("DEPRECATION")
            assertFalse(context.getSystemService(ActivityManager::class.java).getRunningServices(100)
                .any { it.service.className == MainService::class.java.name })
            assertFalse(prefs.getBoolean("quick_sync", false))
            assertFalse(prefs.getBoolean("screenshot_sync", false))

            // Exercise the original sync producer without starting a service or making a network request.
            withContext(Dispatchers.Main) { legacy.start() }
            val shared = image("shared")
            withTimeout(10000) {
                while (shared.toString() !in callbacks) delay(100)
            }
            val merged = awaitRows("shared").single()
            delay(5500)
            assertEquals(listOf(shared.toString()), callbacks.toList())
            assertEquals(listOf(merged.id), rows("shared").map { it.id })
            withContext(Dispatchers.Main) { legacy.stop() }

            withContext(Dispatchers.Main) { clipboard.captureScreenshots.setValue(false) }
            image("disabled")
            delay(1500)
            assertTrue(rows("disabled").isEmpty())
            withContext(Dispatchers.Main) { clipboard.captureScreenshots.setValue(true) }
            image("reenabled")
            awaitRows("reenabled")
            assertTrue(rows("disabled").isEmpty())

            withContext(Dispatchers.Main) { clipboard.clipboardListening.setValue(false) }
            image("historyoff")
            delay(1500)
            assertTrue(rows("historyoff").isEmpty())
            withContext(Dispatchers.Main) { clipboard.clipboardListening.setValue(true) }
            image("historyon")
            awaitRows("historyon")
            assertTrue(rows("historyoff").isEmpty())
            assertFalse(prefs.getBoolean("quick_sync", false))
            assertFalse(prefs.getBoolean("screenshot_sync", false))
        } finally {
            withContext(Dispatchers.Main) {
                legacy.stop()
                clipboard.captureScreenshots.setValue(false)
            }
            savedImages.forEach { context.contentResolver.delete(it, null, null) }
            val entries = ClipboardManager.search(token, ClipboardCategory.Media).entries
            ClipboardManager.finishDelete(ClipboardManager.deleteAll(entries.map { it.id }))
            withContext(Dispatchers.Main) {
                prefs.edit().apply {
                    listOf(clipboard.captureScreenshots.key, clipboard.clipboardListening.key,
                        clipboard.clipboardHistoryLimitMedia.key).forEach { key ->
                        when (val old = previous[key]) {
                            is Boolean -> putBoolean(key, old)
                            is Int -> putInt(key, old)
                            else -> remove(key)
                        }
                    }
                    for (key in listOf("screenshot_sync_handled_items", "clipboard_screenshot_handled_items")) {
                        @Suppress("UNCHECKED_CAST")
                        val old = previous[key] as? Set<String>
                        if (old == null) remove(key) else putStringSet(key, old)
                    }
                }.commit()
                context.clipboardManager.clearPrimaryClip()
                activity?.finish()
            }
        }
    }

    private fun assumeIsolated() {
        assumeTrue(Build.VERSION.SDK_INT >= 29 &&
            InstrumentationRegistry.getArguments().getString("isolatedIme") == "true")
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private suspend fun verifySettingsSwitch() {
        val notifications = AppPrefs.getInstance().internal.needNotifications
        val previous = notifications.getValue()
        withContext(Dispatchers.Main) { notifications.setValue(false) }
        var activity: MainActivity? = null
        try {
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_RUN
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, SettingsRoute.Clipboard)
            }) as MainActivity
            val host = activity
            withContext(Dispatchers.Main) {
                val preference = withTimeout(10000) {
                    var row: Preference? = null
                    while (row == null) {
                        val nav = host.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().firstOrNull()
                        val page = nav?.childFragmentManager?.fragments
                            ?.filterIsInstance<ClipboardSettingsFragment>()?.firstOrNull()
                        row = page?.findPreference("clipboard_capture_screenshots")
                        if (row == null) delay(100)
                    }
                    row
                }
                assertNotNull("Permission handler was not bound during screen creation", preference.onPreferenceChangeListener)
                assertTrue(preference.callChangeListener(true))
                assertTrue(preference.callChangeListener(false))
            }
        } finally {
            withContext(Dispatchers.Main) {
                activity?.finish()
                notifications.setValue(previous)
            }
        }
    }

    private suspend fun showKeyboard(): ComponentActivity {
        val activity = instrumentation.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        withContext(Dispatchers.Main) {
            val editor = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                isSaveEnabled = false
            }
            activity.setContentView(editor)
            editor.requestFocus()
            val imm = requireNotNull(activity.getSystemService(InputMethodManager::class.java))
            withTimeout(30000) {
                while (WindowInspector.getGlobalWindowViews().asSequence().flatMap { it.allViews }
                        .filterIsInstance<InputView>().none {
                            it.isShown && it.service.isInputViewShown &&
                                it.service.currentInputEditorInfo?.packageName == context.packageName
                        }) {
                    imm.showSoftInput(editor, 0)
                    delay(100)
                }
            }
        }
        return activity
    }
}
