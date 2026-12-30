/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.core.view.allViews
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.UserDataManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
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
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.input.keyboard.SpaceKey
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.ui.main.ClipboardCategoryActivity
import org.fcitx.fcitx5.android.ui.main.PhraseEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.preview.showSavedKeyboardTrial
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class InputReplayTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun phraseEditorKeepsDraftOnlyAcrossRecreation() = runBlocking {
        val intent = Intent(context, PhraseEditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun launch() = instrumentation.startActivitySync(intent) as PhraseEditorActivity
        suspend fun fields(owner: PhraseEditorActivity) = withContext(Dispatchers.Main) {
            withTimeout(5000) {
                while (true) {
                    val inputs = owner.window.decorView.allViews.filterIsInstance<EditText>().toList()
                    if (inputs.size == 3 && inputs.all { it.isEnabled }) return@withTimeout inputs
                    delay(20)
                }
                error("No phrase editor")
            }
        }
        var activity = launch()
        try {
            val before = fields(activity)
            val values = listOf("Title", "  A\nB\n", "Group")
            val monitor = instrumentation.addMonitor(PhraseEditorActivity::class.java.name, null, false)
            try {
                instrumentation.runOnMainSync {
                    before.forEachIndexed { index, field ->
                        assertFalse(field.isSaveEnabled)
                        field.setText(values[index])
                    }
                    before[1].requestFocus()
                    before[1].setSelection(2, 4)
                    activity.recreate()
                }
                activity = requireNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10000))
                    as PhraseEditorActivity
            } finally {
                instrumentation.removeMonitor(monitor)
            }
            val after = fields(activity)
            instrumentation.runOnMainSync {
                assertEquals(values, after.map { it.text.toString() })
                assertEquals(2, after[1].selectionStart)
                assertEquals(4, after[1].selectionEnd)
                activity.finish()
            }
            instrumentation.waitForIdleSync()
            activity = launch()
            val fresh = fields(activity)
            instrumentation.runOnMainSync { assertTrue(fresh.all { it.text.isEmpty() }) }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun groupEditorDistinguishesEmptySelectionAndRestoresBulkActions() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedIme") == "true")
        val ids = listOf("first", "second").map {
            requireNotNull(ClipboardManager.importLocalEntry(
                "fixture-$it", attachment = false, notifyListeners = false
            )).id
        }
        val group = ClipboardManager.saveGroup(null, "Group fixture")
        var activity: ClipboardCategoryActivity? = null
        fun open(entries: List<Int>) {
            activity = instrumentation.startActivitySync(Intent(context, ClipboardCategoryActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("entries", entries.toIntArray())
            }) as ClipboardCategoryActivity
        }
        suspend fun edit(action: (CheckBox, (Int) -> Button) -> Unit) = withContext(Dispatchers.Main) {
            val root = requireNotNull(activity).window.decorView
            val box = withTimeout(5000) {
                while (true) {
                    val row = root.allViews.filterIsInstance<CheckBox>().firstOrNull { it.text.toString() == "Group fixture" }
                    if (row != null) return@withTimeout row
                    delay(20)
                }
                error("No category row")
            }
            action(box) { id ->
                root.allViews.filterIsInstance<Button>().first { it.text.toString() == context.getString(id) }
            }
        }
        suspend fun awaitSave() {
            withContext(Dispatchers.Main) {
                withTimeout(5000) { while (activity?.isFinishing != true) delay(20) }
            }
            instrumentation.waitForIdleSync()
        }
        try {
            open(ids)
            edit { box, button ->
                val add = button(R.string.clipboard_add_selected)
                assertFalse(add.isEnabled)
                assertTrue(box.performClick())
                assertTrue(add.isEnabled)
                assertTrue(add.performClick())
            }
            awaitSave()
            ids.forEach { assertEquals(listOf(group), ClipboardManager.groupsForEntry(it)) }
            open(ids.take(1))
            edit { box, _ ->
                assertTrue(box.isChecked)
                assertTrue(box.performClick())
                assertFalse(box.isChecked)
            }
            val monitor = instrumentation.addMonitor(ClipboardCategoryActivity::class.java.name, null, false)
            try {
                instrumentation.runOnMainSync { requireNotNull(activity).recreate() }
                activity = instrumentation.waitForMonitorWithTimeout(monitor, 10000) as ClipboardCategoryActivity
            } finally {
                instrumentation.removeMonitor(monitor)
            }
            edit { box, button ->
                assertFalse(box.isChecked)
                assertTrue(button(R.string.save).performClick())
            }
            awaitSave()
            assertTrue(ClipboardManager.groupsForEntry(ids[0]).isEmpty())
            assertEquals(listOf(group), ClipboardManager.groupsForEntry(ids[1]))
            open(ids)
            edit { box, button ->
                assertTrue(box.performClick())
                assertTrue(button(R.string.clipboard_remove_selected).performClick())
            }
            awaitSave()
            ids.forEach { assertTrue(ClipboardManager.groupsForEntry(it).isEmpty()) }
        } finally {
            instrumentation.runOnMainSync { activity?.finish() }
            ClipboardManager.removeGroup(group)
            ClipboardManager.finishDelete(ClipboardManager.deleteAll(ids))
        }
    }

    @Test
    fun restoreRebindsOnlyBackedUpAttachmentsFromOtherVariants() {
        val root = File(context.cacheDir, "media-restore-${System.nanoTime()}")
        val database = root.resolve("databases/clbdb")
        val original = root.resolve("source.db")
        val path = "a".repeat(64) + "/图片 1.png"
        val encoded = Uri.encode(path, "/")
        val other = ClipboardUriStore.retainedPrefix("org.fcitx.fcitx5.android.fx") + encoded
        val current = ClipboardUriStore.retainedPrefix(context.packageName) + encoded
        val external = ClipboardUriStore.retainedPrefix("other.app") + encoded
        val fixture = listOf(other, other, external, other + ".missing", current)
        try {
            check(database.parentFile!!.mkdirs())
            val image = root.resolve("clipboard_retained/$path")
            check(image.parentFile!!.mkdirs())
            image.writeBytes(byteArrayOf(1, 2, 3))
            SQLiteDatabase.openOrCreateDatabase(original, null).use { source ->
                check(source.enableWriteAheadLogging())
                source.execSQL("CREATE TABLE clipboard(id INTEGER PRIMARY KEY, text TEXT, attachment INTEGER)")
                source.version = 9
                fixture.forEachIndexed { index, uri ->
                    source.execSQL(
                        "INSERT INTO clipboard VALUES(?, ?, ?)",
                        arrayOf<Any>(index, uri, if (index == 1) 0 else 1)
                    )
                }
                original.copyTo(database)
                File(original.path + "-wal").copyTo(File(database.path + "-wal"))
                UserDataManager.rebindRetainedMedia(root)
                UserDataManager.rebindRetainedMedia(root)
                fun entries(db: SQLiteDatabase) =
                    db.rawQuery("SELECT text FROM clipboard ORDER BY id", null).use { rows ->
                        buildList { while (rows.moveToNext()) add(rows.getString(0)) }
                    }
                assertEquals(fixture, entries(source))
                SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { restored ->
                    assertEquals(listOf(current) + fixture.drop(1), entries(restored))
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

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

    @Test
    fun selectedPrefix() = withEngine {
        setAddonConfig("pinyin", RawConfig(arrayOf(
            RawConfig("PreeditMode", "Do not show"), RawConfig("Prediction", false),
            RawConfig("PinyinInPreedit", false), RawConfig("BackSpaceToUnselect", false)
        )))
        "wojintian".forEach { sendKey(it) }
        awaitPanel("wojintian")
        val prefix = getCandidates(0, 128)
        val index = prefix.indexOfFirst { it.text == "我" }
        assertTrue(index >= 0)
        assertTrue(selectVisible(index, prefix[index].token, 2L) { true })
        awaitPanel("我jintian")
        assertTrue(movePanelCursor(inputPanelCached.editRevision, 0) { true })
        withTimeout(3000) { while (inputPanelCached.preedit.cursor != 1) delay(5) }
        sendKey('a')
        awaitPanel("我ajintian")
        sendKey("BackSpace")
        awaitPanel("我jintian")

        // Changing pinyin options resets the context. Start a fresh composition for the default.
        reset()
        setAddonConfig("pinyin", RawConfig(arrayOf(RawConfig("BackSpaceToUnselect", true))))
        "wojintian".forEach { sendKey(it) }
        awaitPanel("wojintian")
        val again = getCandidates(0, 128)
        val next = again.indexOfFirst { it.text == "我" }
        assertTrue(next >= 0)
        assertTrue(selectVisible(next, again[next].token, 2L) { true })
        awaitPanel("我jintian")
        sendKey("BackSpace")
        awaitPanel("wojintian")
    }

    @Test
    fun shuangpinEdits() = withEngine {
        setAddonConfig("pinyin", RawConfig(arrayOf(RawConfig("PinyinInPreedit", false))))
        activateIme("shuangpin")
        assertEquals("shuangpin", currentIme().uniqueName)
        "nihk".forEach { sendKey(it) }
        awaitPanel("nihk")
        moveToLetter(2)
        sendKey("BackSpace")
        awaitPanel("nhk")
        sendKey('i')
        awaitPanel("nihk")

        // Exercise mapping when two physical keys expand to a longer syllable.
        reset()
        setAddonConfig("pinyin", RawConfig(arrayOf(RawConfig("PinyinInPreedit", true))))
        "nihk".forEach { sendKey(it) }
        awaitPanel("nihao")
        moveToLetter(3)
        sendKey("BackSpace")
        sendKey('h')
        awaitPanel("nihao")
    }

    @Test
    fun expandedPage() = withEngine {
        "shi".forEach { sendKey(it) }
        awaitPanel("shi")
        val original = getCandidates(0, 1).single()
        offsetCandidatePage(1, 17)
        assertFalse(selectVisible(0, original.token, 3L) { true })
        val expanded = getCandidates(0, 1).single()
        assertEquals(original.text, expanded.text)
        assertTrue(expanded.token < 0 && expanded.token != original.token)
        coroutineScope {
            val event = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(3000) { eventFlow.filterIsInstance<FcitxEvent.CommitStringEvent>().first() }
            }
            assertTrue(selectVisible(0, expanded.token, 3L) { true })
            val commit = event.await()
            assertEquals(3L, commit.selectionSession)
            assertEquals(expanded.text, commit.data.text)
        }
    }

    private suspend fun FcitxAPI.awaitPanel(expected: String) {
        val ready = withTimeoutOrNull(3000) {
            while (inputPanelCached.editRevision == 0 ||
                inputPanelCached.preedit.toString().replace(" ", "") != expected
            ) delay(5)
            true
        }
        assertTrue("Panel mismatch at length=${expected.length}, actual length=${inputPanelCached.preedit.length}, " +
            "cursor=${inputPanelCached.preedit.cursor}, editable=${inputPanelCached.editRevision != 0}", ready == true)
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

    @Test
    fun cursorModeAndPopupLifetime() {
        val swipe = AppPrefs.getInstance().keyboard.spaceSwipeMoveCursor
        val motion = AppPrefs.getInstance().advanced.disableAnimation
        val saved = swipe.getValue()
        val disabled = motion.getValue()
        val activity = instrumentation.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        val scope = DynamicScope()
        try {
            lateinit var keyboard: BaseKeyboard
            lateinit var popup: PopupComponent
            var actions = 0
            instrumentation.runOnMainSync {
                swipe.setValue(true)
                motion.setValue(true)
                popup = PopupComponent()
                scope += ThemeManager.activeTheme.wrapToUniqueComponent()
                scope += ContextThemeWrapper(activity, R.style.Theme_InputViewTheme).wrapToUniqueComponent()
                scope += popup
                keyboard = object : BaseKeyboard(activity, ThemeManager.activeTheme, {
                    listOf(listOf(SpaceKey(1f)))
                }) {
                    override fun currentLayoutSignature() = "cursor"
                }
                keyboard.keyActionListener = KeyActionListener { _, _ -> actions++ }
                keyboard.popupActionListener = popup.listener
                activity.setContentView(android.widget.FrameLayout(activity).apply {
                    addView(keyboard)
                    addView(popup.root)
                })
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val key = keyboard.keyBoundsInKeyboard().single()
                val x = key.exactCenterX()
                val y = key.exactCenterY()
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, px: Float) {
                    val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, px, y, 0)
                    try {
                        assertTrue(keyboard.dispatchTouchEvent(ev))
                    } finally {
                        ev.recycle()
                    }
                }
                for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
                    send(MotionEvent.ACTION_DOWN, x)
                    assertFalse(keyboard.cursorModeActive)
                    val dx = 22 * context.resources.displayMetrics.density
                    send(MotionEvent.ACTION_MOVE, x + dx)
                    assertTrue(keyboard.cursorModeActive)
                    val before = actions
                    assertTrue(before > 0)
                    send(end, x + dx)
                    assertFalse(keyboard.cursorModeActive)
                    assertEquals(before, actions)
                }
                fun preview(owner: Int) {
                    popup.listener.onPopupAction(PopupAction.BeginAction(owner))
                    popup.listener.onPopupAction(PopupAction.PreviewAction(owner, "a", Rect(100, 200, 200, 300)))
                    assertEquals(1, popup.root.childCount)
                }
                preview(1)
                preview(2)
                popup.listener.onPopupAction(PopupAction.DismissAction(1, immediate = true))
                assertEquals(1, popup.root.childCount)
                popup.listener.onPopupAction(PopupAction.DismissAction(2))
                assertEquals(0, popup.root.childCount)
                motion.setValue(false)
                preview(3)
                popup.listener.onPopupAction(PopupAction.DismissAction(3))
                preview(4)
            }
            SystemClock.sleep(200)
            instrumentation.runOnMainSync {
                assertEquals(1, popup.root.childCount)
                popup.dismissAll()
                assertEquals(0, popup.root.childCount)
            }
        } finally {
            instrumentation.runOnMainSync {
                motion.setValue(disabled)
                swipe.setValue(saved)
                activity.finish()
                scope.clear()
            }
        }
    }

    @Test
    fun savedKeyboardTrialDiscardsInput() {
        val activity = instrumentation.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        try {
            lateinit var field: EditText
            instrumentation.runOnMainSync {
                val dialog = activity.showSavedKeyboardTrial()
                field = dialog.window!!.decorView.allViews.filterIsInstance<EditText>().single()
                assertFalse(field.isSaveEnabled)
                val info = EditorInfo()
                assertTrue(requireNotNull(field.onCreateInputConnection(info)).commitText("abc", 1))
                assertTrue(info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
                assertEquals(3, field.length())
                dialog.dismiss()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { assertEquals(0, field.length()) }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun longPressAndInterception() {
        val activity = instrumentation.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        val prefs = AppPrefs.getInstance().keyboard
        val hold = prefs.longPressDelay.getValue()
        val actions = mutableListOf<KeyActionListener.Source>()
        lateinit var keyboard: BaseKeyboard
        var showCount = 0
        var immediate = 0
        var triggerCount = 0
        try {
            instrumentation.runOnMainSync {
                prefs.longPressDelay.setValue(100)
                keyboard = object : BaseKeyboard(activity, ThemeManager.activeTheme, {
                    listOf(listOf(AlphabetKey("a", "1",
                        popup = arrayOf(KeyDef.Popup.Keyboard.Explicit(arrayOf("A"))), weight = 1f)))
                }) {
                    override fun currentLayoutSignature() = "hold"
                }
                keyboard.keyActionListener = KeyActionListener { _, source -> actions.add(source) }
                keyboard.popupActionListener = PopupActionListener { action ->
                    when (action) {
                        is PopupAction.Show -> {
                            action.shown = true
                            showCount++
                        }
                        is PopupAction.DismissAction -> if (action.immediate) immediate++
                        is PopupAction.TriggerAction -> {
                            triggerCount++
                            action.outAction = KeyAction.CommitAction("A")
                        }
                        else -> {}
                    }
                }
                activity.setContentView(keyboard)
            }
            instrumentation.waitForIdleSync()
            var down = 0L
            fun send(action: Int, xFraction: Float = 0.5f) = instrumentation.runOnMainSync {
                val key = keyboard.keyBoundsInKeyboard().single()
                if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    key.left + xFraction * key.width(), key.exactCenterY(), 0)
                try {
                    assertTrue(keyboard.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
            fun holdUntilPopup(count: Int) {
                send(MotionEvent.ACTION_DOWN)
                runBlocking {
                    withTimeout(2000) {
                        while (withContext(Dispatchers.Main) { showCount < count }) delay(10)
                    }
                }
            }
            holdUntilPopup(1)
            send(MotionEvent.ACTION_CANCEL)
            assertEquals(1, immediate)
            assertEquals(0, triggerCount)
            assertTrue(actions.isEmpty())
            holdUntilPopup(2)
            send(MotionEvent.ACTION_UP)
            assertEquals(1, triggerCount)
            assertEquals(listOf(KeyActionListener.Source.Popup), actions)
            send(MotionEvent.ACTION_DOWN)
            send(MotionEvent.ACTION_CANCEL)
            SystemClock.sleep(180)
            instrumentation.runOnMainSync {
                val key = keyboard.allViews.filterIsInstance<KeyView>().single()
                assertFalse(key.isPressed || key.trackingTouch || key.popupActive)
                assertEquals(2, showCount)
                assertEquals(1, actions.size)
            }
            send(MotionEvent.ACTION_DOWN, 0.98f)
            send(MotionEvent.ACTION_MOVE, 1.001f)
            send(MotionEvent.ACTION_UP, 0.95f)
            assertEquals(listOf(KeyActionListener.Source.Popup, KeyActionListener.Source.Keyboard), actions)
        } finally {
            instrumentation.runOnMainSync {
                prefs.longPressDelay.setValue(hold)
                activity.finish()
            }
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
