/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.view.allViews
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputView
import org.fcitx.fcitx5.android.input.clipboard.ClipboardAdapter
import org.fcitx.fcitx5.android.input.clipboard.ClipboardSearchAdapter
import org.fcitx.fcitx5.android.input.clipboard.ClipboardSearchDraft
import org.fcitx.fcitx5.android.input.clipboard.ClipboardSearchInputState
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Only run on the disposable CI emulator. The recipient is a different UID. */
@RequiresApi(29)
class ClipboardWindowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun pasteAcrossApplications() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(Build.VERSION.SDK_INT >= 29 && args.getString("isolatedIme") == "true")
        val editor = requireNotNull(args.getString("editorPackage"))
        require(editor.matches(Regex("[a-zA-Z0-9_.]+")) && editor != context.packageName)
        val bytes = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val uri = ClipboardUriStore.saveIncoming(context, "window-test.png", bytes)
        val entry = requireNotNull(ClipboardManager.importLocalEntry(
            uri.toString(), attachment = true, type = "image/png", notifyListeners = false
        ))
        val history = AppPrefs.getInstance().internal.lastClipboardCategory
        val old = history.getValue()
        val group = ClipboardManager.saveGroup(null, "Fixture")
        val automation = instrumentation.uiAutomation
        fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand(command)
        ).bufferedReader().use { it.readText() }
        try {
            ClipboardManager.setMembership(listOf(entry.id), setOf(group), emptySet())
            val duplicate = ClipboardManager.importLocalEntry(
                uri.toString(), attachment = true, type = "image/png", notifyListeners = false
            )
            assertEquals(entry.id, duplicate?.id)
            assertEquals(listOf(group), ClipboardManager.groupsForEntry(entry.id))
            history.setValue(ClipboardCategory.Custom(group).name)
            // Force the actual grant to reference the protected file, not its cache copy.
            context.contentResolver.delete(uri, null, null)
            val component = context.packageName + "/org.fcitx.fcitx5.android.input.FcitxInputMethodService"
            if (shell("settings get secure default_input_method").trim() != component) {
                shell("ime enable $component")
                shell("ime set $component")
            }
            assertTrue("IME was not selected", shell("settings get secure default_input_method").trim() == component)
            for (fixture in 0..3) {
                val command = "am start -W -f 0x10008000 -n " +
                    "$editor/org.fcitx.fcitx5.android.common.ImeTestActivity --ei fixture $fixture"
                val start = shell(command)
                assertTrue("Could not start test editor", "Status: ok" in start)
                val bounds = Rect()
                val active = withTimeoutOrNull(5000) {
                    while (true) {
                        val node = automation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        if (node?.packageName?.toString() == editor && node.isEditable) {
                            node.getBoundsInScreen(bounds)
                            if (!bounds.isEmpty) break
                        }
                        delay(100)
                    }
                    true
                }
                assertTrue("Recipient edit field did not acquire focus", active == true)
                shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
                Log.i("InputReplay", "Editor $fixture focused and tapped")
                val input = await("editor $fixture keyboard") {
                    WindowInspector.getGlobalWindowViews().asSequence()
                        .flatMap { it.allViews }.filterIsInstance<InputView>().firstOrNull {
                            val info = it.service.currentInputEditorInfo
                            it.isShown && it.width > 0 && info?.packageName == editor && info.fieldName == "media-$fixture" &&
                                it.service.isInputViewShown && it.service.currentInputConnection != null
                        }
                }
                if (fixture == 0) verifySearchPreview(input, group, entry.id)
                withContext(Dispatchers.Main) {
                    val types = input.service.currentInputEditorInfo?.contentMimeTypes.orEmpty().toList()
                    assertEquals(when (fixture) {
                        0 -> listOf("image/png")
                        2 -> emptyList()
                        else -> listOf("image/*")
                    }, types)
                    if (input.clipboardList() == null) input.executeButtonAction("clipboard")
                }
                val cell = await("fixture $fixture clipboard entry") {
                    val list = input.clipboardList() ?: return@await null
                    val holder = list.findViewHolderForAdapterPosition(0)
                    holder?.itemView?.takeIf {
                        it.width > 0 && it.height > 0 && it.isShown &&
                            (list.adapter as ClipboardAdapter).getEntryAt(0)?.id == entry.id
                    }
                }
                withContext(Dispatchers.Main) {
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, down, action, cell.width / 2f, cell.height / 2f, 0)
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        try {
                            assertTrue(cell.dispatchTouchEvent(event))
                        } finally {
                            event.recycle()
                        }
                    }
                }
                if (fixture == 3) {
                    val options = listOf(R.string.clipboard_copy_image, R.string.share).map(context::getString)
                    await("image fallback options") {
                        WindowInspector.getGlobalWindowViews().firstOrNull { root ->
                            val labels = root.allViews.filterIsInstance<TextView>().filter { it.isShown }
                                .map { it.text.toString() }.toList()
                            options.all { it in labels }
                        }
                    }
                    automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                }
                val expected = if (fixture == 3) "拒收 1 次" else "已接收 1 张 · 3 × 2 · image/png"
                val result = withTimeoutOrNull(6000) {
                    while (automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(expected)
                            ?.any { it.text?.toString() == expected } != true) delay(50)
                    true
                }
                assertTrue("No expected editor acknowledgement for fixture $fixture", result == true)
                Log.i("InputReplay", "Cross-application image fixture=$fixture acknowledged once")
            }
            val retainedUri = Uri.parse(requireNotNull(ClipboardManager.get(entry.id)).text)
            val limit = AppPrefs.getInstance().clipboard.clipboardHistoryLimitMedia
            val previous = limit.getValue()
            var textId: Int? = null
            try {
                limit.setValue(0)
                val pending = ClipboardManager.deleteAll(listOf(entry.id))
                ClipboardManager.undoDelete(pending)
                assertEquals(listOf(group), ClipboardManager.groupsForEntry(entry.id))
                requireNotNull(ClipboardUriStore.openInputStream(context, retainedUri)).close()
                ClipboardManager.removeGroup(group)
                textId = requireNotNull(ClipboardManager.importLocalEntry(
                    "replay-trim", attachment = false, notifyListeners = false
                )).id
                assertNull(ClipboardManager.get(entry.id))
                assertNull(ClipboardUriStore.openInputStream(context, retainedUri)?.use { it.read() })
            } finally {
                limit.setValue(previous)
                textId?.let { ClipboardManager.finishDelete(ClipboardManager.deleteAll(listOf(it))) }
            }
        } finally {
            history.setValue(old)
            ClipboardManager.removeGroup(group)
            ClipboardManager.finishDelete(ClipboardManager.deleteAll(listOf(entry.id)))
            context.contentResolver.delete(uri, null, null)
        }
    }

    private fun InputView.clipboardList() = allViews.filterIsInstance<RecyclerView>()
        .firstOrNull { it.isShown && it.adapter is ClipboardAdapter }

    private suspend fun verifySearchPreview(input: InputView, group: Long, entryId: Int) {
        withContext(Dispatchers.Main) {
            input.openClipboardSearch(ClipboardSearchDraft.phrases(null))
            input.closeClipboardSearch()
            ClipboardAdapter.thumbnailCache.evictAll()
            input.openClipboardSearch(ClipboardSearchDraft(
                ClipboardSearchInputState(), ClipboardCategory.Custom(group), true, false, null
            ))
        }
        try {
            await("uncached image after phrase search") {
                val list = input.allViews.filterIsInstance<RecyclerView>().firstOrNull {
                    it.isShown && it.adapter is ClipboardSearchAdapter
                } ?: return@await null
                val holder = list.findViewHolderForAdapterPosition(0) as? ClipboardSearchAdapter.ViewHolder
                holder?.ui?.preview?.takeIf {
                    it.isShown && it.drawable != null &&
                        (list.adapter as ClipboardSearchAdapter).currentList.singleOrNull()?.id == entryId
                }
            }
            Log.i("InputReplay", "Custom group loaded a fresh thumbnail after phrase search")
        } finally {
            withContext(Dispatchers.Main) { input.closeClipboardSearch() }
        }
    }

    private suspend fun <T : Any> await(name: String, read: () -> T?): T = withContext(Dispatchers.Main) {
        withTimeoutOrNull(15000) {
            var item = read()
            while (item == null) {
                delay(50)
                item = read()
            }
            item
        } ?: run {
            val roots = WindowInspector.getGlobalWindowViews()
            val views = roots.asSequence().flatMap { it.allViews }.filterIsInstance<InputView>().toList()
            Log.i("InputReplay", "IME roots=${roots.size} inputs=${views.size}")
            for (input in views) {
                val service = input.service
                val field = service.currentInputEditorInfo?.fieldName?.takeIf { it in listOf("media-0", "media-1", "media-2", "media-3") }
                Log.i("InputReplay", "IME shown=${input.isShown} width=${input.width} " +
                    "serviceShown=${service.isInputViewShown} field=$field connected=${service.currentInputConnection != null}")
            }
            throw AssertionError("Timed out waiting for $name")
        }
    }
}
