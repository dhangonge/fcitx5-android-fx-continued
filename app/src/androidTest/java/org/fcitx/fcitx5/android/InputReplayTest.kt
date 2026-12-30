/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardMembership
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardGroup
import org.fcitx.fcitx5.android.data.phrases.PhraseBook
import org.fcitx.fcitx5.android.data.phrases.PhraseStore
import org.fcitx.fcitx5.android.data.phrases.SavedPhrase
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.clipboard.ClipboardContentCommitter
import org.fcitx.fcitx5.android.input.clipboard.ClipboardPasteResult
import org.fcitx.fcitx5.android.input.keyboard.AlphabetKey
import org.fcitx.fcitx5.android.input.keyboard.BaseKeyboard
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class InputReplayTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun upgradeClipboardAndRetainCategorizedMedia() = runBlocking {
        val name = "input-replay-${System.nanoTime()}.db"
        val bytes = byteArrayOf(7, 5, 3)
        val cache = ClipboardUriStore.saveIncoming(context, "media-test.png", bytes)
        val folder = java.io.File(context.cacheDir, name)
        var retained: android.net.Uri? = null
        try {
            context.openOrCreateDatabase(name, 0, null).use { old ->
                old.execSQL(
                    "CREATE TABLE clipboard (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "text TEXT NOT NULL, originalText TEXT NOT NULL DEFAULT '', " +
                        "originalRootUri TEXT NOT NULL DEFAULT '', pinned INTEGER NOT NULL, " +
                        "timestamp INTEGER NOT NULL DEFAULT -1, type TEXT NOT NULL DEFAULT 'text/plain', " +
                        "source TEXT NOT NULL DEFAULT 'local', deleted INTEGER NOT NULL DEFAULT 0, " +
                        "sensitive INTEGER NOT NULL DEFAULT 0, attachment INTEGER NOT NULL DEFAULT 0)"
                )
                old.execSQL("INSERT INTO clipboard(text,pinned) VALUES('fixture',1)")
                old.execSQL("INSERT INTO clipboard(text,pinned,attachment,source,type) VALUES(?,0,1,?,'image/png')",
                    arrayOf(cache.toString(), ClipboardEntry.SOURCE_REMOTE))
                old.execSQL("INSERT INTO clipboard(text,pinned) VALUES(?,0)", arrayOf("  A\nB\n"))
                old.version = 8
            }
            val db = Room.databaseBuilder(context, ClipboardDatabase::class.java, name).build()
            try {
                val dao = db.clipboardDao()
                assertEquals(3, dao.itemCount())
                assertTrue(requireNotNull(dao.get(1)).pinned)
                val image = requireNotNull(dao.get(2))
                assertTrue(image.isImage())
                assertEquals(ClipboardEntry.SOURCE_REMOTE, image.source)
                val body = requireNotNull(dao.get(3)).text
                val original = SavedPhrase("fixture", "", body, null, false)
                PhraseStore(folder).update { PhraseBook.Empty.save(original, null) }
                val first = dao.createGroup(ClipboardGroup(name = "one", position = 0))
                val second = dao.createGroup(ClipboardGroup(name = "two", position = 1))
                val durable = android.net.Uri.parse(ClipboardUriStore.retain(context, image.text))
                retained = durable
                dao.retainAttachment(image.id, durable.toString())
                dao.addToGroup(listOf(ClipboardMembership(first, 2), ClipboardMembership(second, 2),
                    ClipboardMembership(second, 3)))
                dao.renameGroup(second, "renamed")
                dao.removeGroup(first)
                assertEquals(listOf(second), dao.groupsForEntry(2))
                assertEquals(listOf(2, 3), dao.searchGroup(second, "a").map { it.id }.sorted())
                assertEquals(0, dao.trimMediaHistory(0))
                assertEquals(0, dao.trimTextHistory(ClipboardEntry.SOURCE_LOCAL, 0))
                assertEquals(listOf(1), dao.findAllIds().toList())
                dao.clearUnfiled()
                assertEquals(2, dao.itemCount())
                context.contentResolver.delete(cache, null, null)
                dao.markAsDeleted(listOf(2))
                assertTrue(durable.toString() in dao.retainedContentUris())
                dao.undoDelete(listOf(2))
                assertEquals(listOf(second), dao.groupsForEntry(2))
                val read = requireNotNull(context.contentResolver.openInputStream(durable)).use { it.readBytes() }
                assertTrue(bytes.contentEquals(read))
                dao.markAsDeleted(listOf(3))
                dao.realDelete(listOf(3))
                assertTrue(dao.groupsForEntry(3).isEmpty())
                dao.removeGroup(second)
                assertEquals(1, dao.itemCount())
                assertEquals(1, dao.trimMediaHistory(0))
                val saved = PhraseStore(folder).read().phrases.single()
                withContext(Dispatchers.Main) {
                    val editor = EditText(context)
                    val input = requireNotNull(editor.onCreateInputConnection(EditorInfo()))
                    assertTrue(input.commitText(saved.body, 1))
                    assertEquals("  A\nB\n", editor.text.toString())
                }
            } finally {
                db.close()
            }
        } finally {
            retained?.let { context.contentResolver.delete(it, null, null) }
            context.contentResolver.delete(cache, null, null)
            context.deleteDatabase(name)
            folder.deleteRecursively()
        }
    }

    @Test
    fun imageCommit() = runBlocking {
        val bytes = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }
        val uri = ClipboardUriStore.saveIncoming(context, "fixture.png", bytes.toByteArray())
        val entry = ClipboardEntry(text = uri.toString(), type = "image/png", attachment = true)
        try {
            withContext(Dispatchers.Main) {
                val editor = EditText(context)
                val info = EditorInfo()
                val committer = ClipboardContentCommitter(context)
                val target = requireNotNull(editor.onCreateInputConnection(info))
                var calls = 0
                var accept = true
                val connection = object : InputConnectionWrapper(target, false) {
                    override fun commitContent(content: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
                        calls++
                        assertTrue(content.description.hasMimeType("image/png"))
                        assertEquals(InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, flags)
                        assertEquals(uri, content.contentUri)
                        return accept
                    }
                }
                info.contentMimeTypes = arrayOf("image/*")
                assertEquals(ClipboardPasteResult.Committed, committer.paste(entry, info, connection) { true })
                info.contentMimeTypes = null
                assertEquals(ClipboardPasteResult.Committed, committer.paste(entry, info, connection) { true })
                accept = false
                assertEquals(ClipboardPasteResult.Rejected, committer.paste(entry, info, connection) { true })
                assertEquals(ClipboardPasteResult.Stale, committer.paste(entry, info, connection) { false })
                withContext(Dispatchers.IO) { context.contentResolver.delete(uri, null, null) }
                assertEquals(ClipboardPasteResult.Failed, committer.paste(entry, info, connection) { true })
                assertEquals(3, calls)
                assertTrue(editor.text.isEmpty())
                committer.finishInput()
            }
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test
    fun panelAndCandidateIdentity() = withEngine {
        for (mode in listOf("Do not show", "Commit preview", "Composing pinyin")) {
            reset()
            setAddonConfig("pinyin", RawConfig(arrayOf(RawConfig("PreeditMode", mode), RawConfig("Prediction", false))))
            assertEquals(mode, getAddonConfig("pinyin")["cfg"]["PreeditMode"].value)
            "wojintainqubeijing".forEach { sendKey(it) }
            awaitPanel("wojintainqubeijing")
            val before = inputPanelCached.editRevision
            assertFalse(movePanelCursor(before, 0) { false })
            moveToLetter(0)
            moveToLetter(18)
            moveToLetter(7)
            sendKey("BackSpace")
            awaitPanel("wojintinqubeijing")
            assertFalse(movePanelCursor(before, 1) { true })
            moveToLetter(7)
            sendKey('a')
            awaitPanel("wojintianqubeijing")
            moveToLetter(18)
            val word = getCandidates(0, 1).first()
            assertTrue(selectVisible(0, word.token, 1L) { true })
            assertFalse(selectVisible(0, word.token, 1L) { true })
        }

        reset()
        sendKey('n')
        awaitPanel("n")
        val stale = getCandidates(0, 1).first()
        sendKey('i')
        awaitPanel("ni")
        assertFalse(selectVisible(0, stale.token, 1L) { true })
        val current = getCandidates(0, 1).first()
        assertEquals(current, getCandidates(0, 1).first())
        assertFalse(selectVisible(0, current.token, 1L) { false })
        assertTrue(selectVisible(0, current.token, 1L) { true })
        assertFalse(selectVisible(0, current.token, 1L) { true })
    }

    private suspend fun FcitxAPI.awaitPanel(expected: String) {
        withTimeout(3000) {
            while (inputPanelCached.editRevision == 0 ||
                inputPanelCached.preedit.toString().replace(" ", "") != expected
            ) delay(5)
        }
    }

    private suspend fun FcitxAPI.moveToLetter(count: Int) {
        val panel = inputPanelCached
        val display = panel.preedit.toString()
        var offset = 0
        repeat(count) {
            while (display[offset] == ' ') offset++
            offset++
        }
        assertTrue(movePanelCursor(panel.editRevision, display.codePointCount(0, offset)) { true })
        withTimeout(3000) {
            while (true) {
                val text = inputPanelCached.preedit
                if (text.cursor >= 0 && text.toString().take(text.cursor).count { it != ' ' } == count) break
                delay(5)
            }
        }
    }

    private fun withEngine(block: suspend FcitxAPI.() -> Unit) = runBlocking {
        val client = "input-replay"
        try {
            withTimeout(90000) {
                FcitxDaemon.connect(client).runOnReady {
                    val enabled = enabledIme().map { it.uniqueName }
                    val uid = Process.myUid()
                    setEnabledIme(arrayOf("pinyin", "shuangpin"))
                    activate(uid, context.packageName)
                    setCapFlags(CapabilityFlags.DefaultFlags)
                    focus(true)
                    activateIme("pinyin")
                    assertEquals("pinyin", currentIme().uniqueName)
                    setCandidatePagingMode(1)
                    val saved = getAddonConfig("pinyin")["cfg"]
                    try {
                        block()
                    } finally {
                        reset()
                        setAddonConfig("pinyin", saved)
                        focus(false)
                        deactivate(uid)
                        setEnabledIme(enabled.toTypedArray())
                    }
                }
            }
        } finally {
            FcitxDaemon.disconnect(client)
        }
    }

    @Test
    fun overlappingPresses() {
        val pref = AppPrefs.getInstance().advanced.vivoKeypressWorkaround
        val saved = pref.getValue()
        val activity = instrumentation.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            for (compat in listOf(false, true)) {
                val letters = StringBuilder()
                lateinit var keyboard: BaseKeyboard
                instrumentation.runOnMainSync {
                    pref.setValue(compat)
                    keyboard = object : BaseKeyboard(activity, ThemeManager.activeTheme, {
                        listOf(listOf(
                            AlphabetKey("a", "1", popup = emptyArray(), weight = 0.5f),
                            AlphabetKey("b", "2", popup = emptyArray(), weight = 0.5f)
                        ))
                    }) {
                        override fun currentLayoutSignature() = "fixture"
                    }
                    keyboard.keyActionListener = KeyActionListener { action, _ ->
                        letters.append((action as KeyAction.FcitxKeyAction).act)
                    }
                    activity.setContentView(keyboard)
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    val keys = keyboard.keyBoundsInKeyboard()
                    assertEquals(2, keys.size)
                    val down = SystemClock.uptimeMillis()
                    fun dispatch(action: Int, vararg indices: Int) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, indices.size,
                            Array(indices.size) { i -> MotionEvent.PointerProperties().apply {
                                id = i
                                toolType = MotionEvent.TOOL_TYPE_FINGER
                            } },
                            Array(indices.size) { i -> MotionEvent.PointerCoords().apply {
                                x = keys[indices[i]].exactCenterX()
                                y = keys[indices[i]].exactCenterY()
                                pressure = 1f
                                size = 1f
                            } },
                            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                        try {
                            assertTrue(keyboard.dispatchTouchEvent(event))
                        } finally {
                            event.recycle()
                        }
                    }
                    val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                    dispatch(MotionEvent.ACTION_DOWN, 0)
                    dispatch(MotionEvent.ACTION_POINTER_DOWN or second, 0, 1)
                    dispatch(MotionEvent.ACTION_POINTER_UP or second, 0, 1)
                    dispatch(MotionEvent.ACTION_UP, 0)
                    assertEquals("ordered taps, compat=$compat", "ab", letters.toString())
                    letters.clear()
                    dispatch(MotionEvent.ACTION_DOWN, 0)
                    dispatch(MotionEvent.ACTION_POINTER_DOWN or second, 0, 0)
                    dispatch(MotionEvent.ACTION_POINTER_UP or second, 0, 0)
                    dispatch(MotionEvent.ACTION_UP, 0)
                    assertEquals("one key, compat=$compat", "a", letters.toString())
                    letters.clear()
                    dispatch(MotionEvent.ACTION_DOWN, 0)
                    dispatch(MotionEvent.ACTION_CANCEL, 0)
                    assertTrue(letters.isEmpty())
                    dispatch(MotionEvent.ACTION_DOWN, 0)
                    dispatch(MotionEvent.ACTION_POINTER_DOWN or second, 0, 1)
                    dispatch(MotionEvent.ACTION_POINTER_UP or second, 0, 1)
                    assertTrue(letters.isEmpty())
                    dispatch(MotionEvent.ACTION_CANCEL, 0)
                    assertEquals("cancel one finger, compat=$compat", "b", letters.toString())
                    Log.i("InputReplay", "Overlap, cancellation and same-key checks passed compat=$compat")
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                pref.setValue(saved)
                activity.finish()
            }
        }
    }
}
