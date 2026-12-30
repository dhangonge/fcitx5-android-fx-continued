/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.inspector.WindowInspector
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.core.view.allViews
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.phrases.PhraseBook
import org.fcitx.fcitx5.android.data.phrases.PhraseStore
import org.fcitx.fcitx5.android.data.phrases.SavedPhrase
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputView
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.floating.FloatingCandidatesMode
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.input.phrases.PhraseAdapter
import org.fcitx.fcitx5.android.input.preedit.PreeditLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** On an isolated runner with this debug IME selected. No instrumentation in production. */
@RequiresApi(29)
class KeyboardFrameTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun keyToPreeditFrame() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 29 &&
            InstrumentationRegistry.getArguments().getString("isolatedIme") == "true")
        val activity = instrumentation.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        lateinit var editor: EditText
        try {
            val input = withContext(Dispatchers.Main) {
                editor = EditText(activity).apply {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    isSaveEnabled = false
                }
                activity.setContentView(editor)
                editor.requestFocus()
                val imm = requireNotNull(activity.getSystemService(InputMethodManager::class.java))
                withTimeout(30000) {
                    var ime: InputView? = null
                    while (ime == null) {
                        if (editor.hasWindowFocus()) imm.showSoftInput(editor, 0)
                        delay(150)
                        ime = WindowInspector.getGlobalWindowViews().asSequence()
                            .flatMap { it.allViews }.filterIsInstance<InputView>()
                            .firstOrNull { it.isShown && it.width > 0 && it.service.currentInputEditorInfo?.packageName == context.packageName }
                    }
                    requireNotNull(ime)
                }
            }
            input.fcitx.runOnReady {
                val enabled = enabledIme().map { it.uniqueName }
                val previous = currentIme().uniqueName
                // Let subtype synchronization on Android 14+ finish before measuring.
                setEnabledIme(arrayOf("pinyin", "shuangpin"))
                val saved = getAddonConfig("pinyin")["cfg"]
                try {
                    setAddonConfig("pinyin", RawConfig(arrayOf(
                        RawConfig("CloudPinyinEnabled", false),
                        RawConfig("Prediction", false),
                        RawConfig("PreeditMode", "Do not show")
                    )))
                    input.service.postFcitxJob { activateIme("pinyin") }.join()
                    withTimeout(10000) {
                        do {
                            if (currentIme().uniqueName != "pinyin") activateIme("pinyin")
                            delay(200)
                        } while (currentIme().uniqueName != "pinyin")
                    }
                    instrumentation.waitForIdleSync()
                    assertEquals("pinyin", currentIme().uniqueName)
                    val line = withContext(Dispatchers.Main) {
                        input.allViews.filterIsInstance<PreeditLine>().first()
                    }
                    val hardware = withContext(Dispatchers.Main) { input.isHardwareAccelerated }
                    val end = if (hardware) "commit" else "after_draw"
                    Log.i("InputReplay", "frame api=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.first()} end=$end")
                    measurePairedTaps(input, line, hardware, end)
                    // Hit the real line in InputView, including its padding and any horizontal scroll.
                    reset()
                    "wojintainqubeijing".forEach { sendKey(it) }
                    withTimeout(3000) {
                        while (withContext(Dispatchers.Main) {
                            !line.isShown || line.isLayoutRequested ||
                                line.text.toString().replace(" ", "") != "wojintainqubeijing"
                        }) delay(10)
                    }
                    withContext(Dispatchers.Main) {
                        val bounds = Rect(0, 0, line.width, line.height)
                        input.offsetDescendantRectToMyCoords(line, bounds)
                        val start = line.text.indices.first { i -> line.text.take(i + 1).count { it != ' ' } == 7 } + 1
                        val x = bounds.left + line.totalPaddingLeft + line.layout.getPrimaryHorizontal(start)
                        assertTrue(x in bounds.left.toFloat()..bounds.right.toFloat())
                        val down = SystemClock.uptimeMillis()
                        input.pointer(down, MotionEvent.ACTION_DOWN, x, bounds.exactCenterY())
                        input.pointer(down, MotionEvent.ACTION_UP, x, bounds.exactCenterY())
                    }
                    withTimeout(3000) {
                        while (true) {
                            val text = inputPanelCached.preedit
                            if (text.cursor >= 0 && text.toString().take(text.cursor).count { it != ' ' } == 7) break
                            delay(5)
                        }
                    }
                    sendKey("BackSpace")
                    sendKey("Right")
                    sendKey('a')
                    withTimeout(3000) {
                        while (inputPanelCached.preedit.toString().replace(" ", "") != "wojintianqubeijing") delay(10)
                    }
                    rejectReboundCandidate(input, editor)
                    selectEdgeSuggestion(input, line, hardware, editor)
                    dragAcrossLongInput(input, line)
                    pasteSavedPhrase(input, line, editor)
                    editFloatingPreedit(input, editor)
                } finally {
                    reset()
                    setAddonConfig("pinyin", saved)
                    setEnabledIme(enabled.toTypedArray())
                    activateIme(previous)
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private suspend fun FcitxAPI.measurePairedTaps(
        input: InputView, line: PreeditLine, hardware: Boolean, end: String
    ) {
        val pref = AppPrefs.getInstance().keyboard.pinyinTouchCorrection
        val saved = pref.getValue()
        val baseline = ArrayList<Long>()
        val experiment = ArrayList<Long>()
        try {
            // Warm up each path, then counterbalance the order of two identical touch sequences.
            repeat(7) { pass ->
                for (turn in 0..1) {
                    val enabled = (turn + pass) % 2 == 1
                    withContext(Dispatchers.Main) { pref.setValue(enabled) }
                    for (keys in listOf("nihaozhongguo", "mingtianqubeijing")) {
                        reset()
                        awaitUi("empty frame between samples") { !line.isShown || line.text.isEmpty() }
                        keys.indices.forEach { i ->
                            val x = if (i == 1) 0.09f else 0.5f
                            val micros = tap(input, line, keys.substring(0, i + 1), hardware, x)
                            if (pass != 0) (if (enabled) experiment else baseline).add(micros)
                        }
                    }
                }
            }
        } finally {
            withContext(Dispatchers.Main) { pref.setValue(saved) }
        }
        logTiming("key_to_preedit_${end}_us", baseline)
        logTiming("touch_key_to_preedit_${end}_us", experiment)
    }

    private suspend fun FcitxAPI.pasteSavedPhrase(input: InputView, line: PreeditLine, editor: EditText) {
        reset()
        awaitUi("empty panel before phrases") { !line.isShown || line.text.isEmpty() }
        val before = withContext(Dispatchers.Main) { editor.text.toString() }
        val store = PhraseStore.local
        val phrase = SavedPhrase(PhraseBook.newId(), "Replay label", "  A\nB\n", null, true)
        val other = SavedPhrase(PhraseBook.newId(), "Other", "Second", null, false)
        fun results() = input.allViews.filterIsInstance<RecyclerView>()
            .firstOrNull { it.isShown && it.adapter is PhraseAdapter }
        store.update { it.save(phrase, null).save(other, null) }
        try {
            withContext(Dispatchers.Main) { input.executeButtonAction("saved_phrases") }
            awaitUi("saved phrase panel") { results()?.adapter?.itemCount == 2 }
            withContext(Dispatchers.Main) {
                val search = input.allViews.first {
                    it.isShown && it.contentDescription == context.getString(R.string.phrase_search)
                }
                assertTrue(search.performClick())
                assertTrue(input.clipboardSearchActive)
                assertTrue(input.handleClipboardSearchKeyAction(KeyAction.CommitAction("replay")))
            }
            awaitUi("filtered phrase") {
                val list = results()
                list?.adapter?.itemCount == 1 && list.findViewHolderForAdapterPosition(0) != null
            }
            withContext(Dispatchers.Main) {
                assertEquals(before, editor.text.toString())
                val holder = requireNotNull(results()?.findViewHolderForAdapterPosition(0))
                assertTrue(holder.itemView.performClick())
            }
            awaitUi("multiline phrase committed") {
                !input.clipboardSearchActive && editor.text.toString() == before + phrase.body
            }
            Log.i("InputReplay", "Saved phrase search stayed in the IME and pasted only the exact body")
        } finally {
            store.update { it.delete(phrase).delete(other) }
        }
    }

    private suspend fun awaitUi(label: String, check: () -> Boolean) = withContext(Dispatchers.Main) {
        val reached = withTimeoutOrNull(8000) {
            while (!check()) delay(10)
            true
        }
        assertTrue("UI timeout at $label", reached == true)
    }

    private suspend fun FcitxAPI.editFloatingPreedit(input: InputView, editor: EditText) {
        val mode = AppPrefs.getInstance().candidates.mode
        val previous = mode.getValue()
        val service = input.service
        val before = withContext(Dispatchers.Main) { editor.text.toString() }
        fun visibleLine() = service.candidatesView?.allViews?.filterIsInstance<PreeditLine>()
            ?.firstOrNull { it.isShown && it.width > 0 && !it.isLayoutRequested }
        try {
            reset()
            withContext(Dispatchers.Main) { mode.setValue(FloatingCandidatesMode.Always) }
            instrumentation.waitForIdleSync()
            "nihaoma".forEach { sendKey(it) }
            awaitUi("floating preedit") { visibleLine()?.text?.toString()?.replace(" ", "") == "nihaoma" }
            instrumentation.waitForIdleSync()
            val (x, y, outside) = withContext(Dispatchers.Main) {
                val line = requireNotNull(visibleLine())
                val xy = IntArray(2).also { line.getLocationOnScreen(it) }
                val x = xy[0] + line.totalPaddingLeft + line.layout.getPrimaryHorizontal(1) - line.scrollX
                val y = xy[1] + 0.5f * line.height
                val outside = xy[1] + line.height + line.resources.displayMetrics.density * 16f
                assertTrue("Floating line was clipped", line.getGlobalVisibleRect(Rect()))
                assertTrue("Floating line overlaps keyboard", outside < service.inputView!!.getInputFieldTopY())
                Triple(x, y, outside)
            }
            // Go through Android's popup input window, not directly through the rendered TextView.
            val automation = instrumentation.uiAutomation
            fun gesture(leave: Boolean) {
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, height: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, height, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try {
                        assertTrue(automation.injectInputEvent(event, true))
                    } finally {
                        event.recycle()
                    }
                }
                send(MotionEvent.ACTION_DOWN, y)
                if (leave) send(MotionEvent.ACTION_MOVE, outside)
                send(MotionEvent.ACTION_UP, if (leave) outside else y)
            }
            val end = inputPanelCached.preedit.cursor
            gesture(leave = true)
            service.postFcitxJob {}.join()
            instrumentation.waitForIdleSync()
            assertEquals(end, inputPanelCached.preedit.cursor)
            gesture(leave = false)
            awaitUi("tap through floating receiver") { inputPanelCached.preedit.cursor == 1 }
            sendKey('a')
            awaitUi("floating edit retained suffix") {
                visibleLine()?.text?.toString()?.replace(" ", "") == "naihaoma"
            }
            assertEquals(before, withContext(Dispatchers.Main) { editor.text.toString() })
            Log.i("InputReplay", "Floating preedit accepted a screen tap and cancelled a drag over candidates")
        } finally {
            reset()
            withContext(Dispatchers.Main) { mode.setValue(previous) }
        }
    }

    private suspend fun FcitxAPI.dragAcrossLongInput(input: InputView, line: PreeditLine) {
        reset()
        val raw = "wojintianqubeijingmingtianqushanghaixiageyuequguangzhoumingtianqushanghai"
        raw.forEach { sendKey(it) }
        awaitUi("long preedit text") {
            line.isShown && !line.isLayoutRequested &&
                line.text.toString().replace(" ", "") == raw
        }
        instrumentation.waitForIdleSync()
        withContext(Dispatchers.Main) {
            Log.i("InputReplay", "Long preedit width=${line.width} content=${line.layout.getLineWidth(0)} " +
                "scroll=${line.scrollX} caret=${inputPanelCached.preedit.cursor}")
            assertTrue("The caret at the end must be visible", line.scrollX > 0)
        }
        val down = SystemClock.uptimeMillis()
        suspend fun drag(action: Int, fraction: Float) = withContext(Dispatchers.Main) {
            val xy = IntArray(2).also { line.getLocationInWindow(it) }
            val root = IntArray(2).also { input.getLocationInWindow(it) }
            val x = xy[0] - root[0] + fraction * line.width
            val y = xy[1] - root[1] + line.height * 0.5f
            input.pointer(down, action, x, y)
        }
        drag(MotionEvent.ACTION_DOWN, 0.5f)
        drag(MotionEvent.ACTION_MOVE, 0.01f)
        awaitUi("drag to start") { line.scrollX == 0 && inputPanelCached.preedit.cursor == 0 }
        drag(MotionEvent.ACTION_MOVE, 0.99f)
        awaitUi("drag to end") { line.scrollX > 0 && inputPanelCached.preedit.cursor == line.text.length }
        drag(MotionEvent.ACTION_UP, 0.99f)
        assertEquals(raw, inputPanelCached.preedit.toString().replace(" ", ""))
        Log.i("InputReplay", "Long preedit drag reached both ends")
    }

    private fun InputView.cell(position: Int): CandidateViewHolder? =
        (findViewById<RecyclerView>(R.id.candidate_view)
            ?.findViewHolderForAdapterPosition(position) as? CandidateViewHolder)
            ?.takeIf { it.itemView.isShown && it.itemView.width > 0 }

    private suspend fun FcitxAPI.rejectReboundCandidate(input: InputView, editor: EditText) {
        reset()
        awaitUi("previous candidate cleared") { input.cell(0) == null }
        sendKey('n')
        awaitUi("initial candidate") { input.cell(0) != null }
        val down = SystemClock.uptimeMillis()
        val bounds = Rect()
        val token = withContext(Dispatchers.Main) {
            val holder = requireNotNull(input.cell(0))
            val cell = holder.itemView
            bounds.set(0, 0, cell.width, cell.height)
            input.offsetDescendantRectToMyCoords(cell, bounds)
            input.pointer(down, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY())
            assertTrue(holder.ui.root.trackingTouch)
            holder.candidate.token
        }
        sendKey('i')
        awaitUi("replaced candidate") { input.cell(0)?.let { it.candidate.token != token } == true }
        withContext(Dispatchers.Main) {
            input.pointer(down, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY())
        }
        input.service.postFcitxJob {}.join()
        instrumentation.waitForIdleSync()
        assertEquals("ni", inputPanelCached.preedit.toString().replace(" ", ""))
        assertTrue(withContext(Dispatchers.Main) { editor.text.isEmpty() })
        Log.i("InputReplay", "A rebound candidate did not consume the original press")
    }

    private suspend fun FcitxAPI.selectEdgeSuggestion(
        input: InputView, line: PreeditLine, hardware: Boolean, editor: EditText
    ) {
        val pref = AppPrefs.getInstance().keyboard.pinyinTouchCorrection
        val saved = pref.getValue()
        assertTrue("Touch correction must be opt-in", !saved)
        try {
            // Previously absent targets. A probe is allowed to miss its time budget.
            for (id in listOf(5, 17, 38, 42)) {
                val sample = PinyinSamples.cases[id]
                val keys = sample.input(slip = true)
                suspend fun type(enabled: Boolean, edge: Boolean) {
                    reset()
                    awaitUi("empty panel") { !line.isShown || line.text.isEmpty() }
                    withContext(Dispatchers.Main) { pref.setValue(enabled) }
                    keys.indices.forEach { i ->
                        val x = if (edge) sample.x(i, true) / 100f else 0.5f
                        tap(input, line, keys.substring(0, i + 1), hardware, x)
                    }
                    assertEquals(keys, inputPanelCached.preedit.toString().replace(" ", ""))
                }
                type(enabled = false, edge = true)
                val baseline = getCandidates(0, 5).map { it.text }
                assertTrue(sample.target !in baseline)
                type(enabled = true, edge = false)
                assertEquals(baseline, getCandidates(0, 5).map { it.text })
                type(enabled = true, edge = true)
                val words = getCandidates(0, 5)
                assertEquals(baseline.first(), words.first().text)
                if (words.getOrNull(1)?.text != sample.target) continue
                assertEquals("≈", words[1].comment)
                awaitUi("edge candidate") { input.cell(1)?.candidate?.text == sample.target }
                withContext(Dispatchers.Main) {
                    assertTrue(requireNotNull(input.cell(1)).itemView.performClick())
                }
                awaitUi("editor acknowledgement") { editor.text.toString() == sample.target && !line.isShown }
                input.service.postFcitxJob {}.join()
                instrumentation.waitForIdleSync()
                assertEquals(sample.target, withContext(Dispatchers.Main) { editor.text.toString() })
                Log.i("InputReplay", "Edge suggestion selected once through the keyboard, case=$id")
                return
            }
            throw AssertionError("No touch suggestion from the 26-key keyboard")
        } finally {
            withContext(Dispatchers.Main) { pref.setValue(saved) }
        }
    }

    private suspend fun tap(
        input: InputView, line: PreeditLine, expected: String, hardware: Boolean, fraction: Float = 0.5f
    ): Long =
        withContext(Dispatchers.Main) {
            val keyboard = input.allViews.filterIsInstance<TextKeyboard>().first { it.isShown }
            val key = keyboard.allViews.filterIsInstance<KeyView>().first {
                (it.def as? KeyDef.Appearance.Text)?.displayText?.lowercase() == expected.last().toString()
            }
            val bounds = Rect(0, 0, key.width, key.height)
            input.offsetDescendantRectToMyCoords(key, bounds)
            val complete = CompletableDeferred<Long>()
            val observer = input.viewTreeObserver
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (line.isShown && line.text.toString().replace(" ", "") == expected) {
                        observer.removeOnPreDrawListener(this)
                        val done = Runnable { complete.complete(SystemClock.elapsedRealtimeNanos()) }
                        if (hardware) observer.registerFrameCommitCallback(done) else input.post(done)
                    }
                    return true
                }
            }
            observer.addOnPreDrawListener(listener)
            val start = SystemClock.elapsedRealtimeNanos()
            try {
                val down = SystemClock.uptimeMillis()
                val x = bounds.left + fraction * bounds.width()
                input.pointer(down, MotionEvent.ACTION_DOWN, x, bounds.exactCenterY())
                input.pointer(down, MotionEvent.ACTION_UP, x, bounds.exactCenterY())
                val frame = withTimeout(4000) { complete.await() }
                (frame - start) / 1000L
            } finally {
                if (observer.isAlive) observer.removeOnPreDrawListener(listener)
            }
        }

    private fun View.pointer(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            assertTrue(dispatchTouchEvent(event))
        } finally {
            event.recycle()
        }
    }
}
