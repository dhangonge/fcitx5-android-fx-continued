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
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.input.InputView
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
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
        try {
            val input = withContext(Dispatchers.Main) {
                val editor = EditText(activity).apply {
                    inputType = InputType.TYPE_CLASS_TEXT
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
                    val time = ArrayList<Long>()
                    repeat(7) { pass ->
                        for (keys in listOf("nihaozhongguo", "mingtianqubeijing")) {
                            reset()
                            withTimeout(3000) {
                                while (withContext(Dispatchers.Main) { line.isShown && line.text.isNotEmpty() }) delay(5)
                            }
                            keys.indices.forEach { i ->
                                val micros = tap(input, line, keys.substring(0, i + 1), hardware)
                                if (pass != 0) time.add(micros)
                            }
                        }
                    }
                    logTiming("key_to_preedit_${end}_us", time)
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

    private suspend fun tap(input: InputView, line: PreeditLine, expected: String, hardware: Boolean): Long =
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
                input.pointer(down, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY())
                input.pointer(down, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY())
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
