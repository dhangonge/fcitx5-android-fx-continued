/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.common

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A separate editor process for testing a signed IME without opening a chat or sending data. */
class ImeTestActivity : Activity() {
    private lateinit var result: TextView
    private var received = 0
    private var rejected = 0
    private var restarts = 0
    private var replayEditor: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (resources.displayMetrics.density * 16).toInt()
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding * 3, padding, padding)
        }
        result = TextView(this).apply {
            textSize = 18f
            text = "输入法兼容性测试"
        }
        fields.addView(result)
        val restart = CheckBox(this).apply { text = "文字变化时重启输入" }
        fields.addView(restart)
        val plain = EditText(this).apply {
            hint = "普通文本"
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (!restart.isChecked || !hasFocus()) return
                    getSystemService(InputMethodManager::class.java)?.restartInput(this@apply)
                    result.text = "重启 ${++restarts} 次，文本长度 ${s?.length ?: 0}"
                }
            })
        }
        fields.addView(plain)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            val fixtures = listOf(
                MediaEditor("image/png", false, "仅接收 PNG"),
                MediaEditor("image/*", false, "接收图片"),
                MediaEditor("image/*", false, "接收图片，未声明类型", advertise = false),
                MediaEditor("image/*", true, "声明支持图片，但拒绝提交")
            )
            val selected = fixtures.getOrNull(intent.getIntExtra("fixture", -1))
            if (selected == null) {
                fixtures.forEach { fields.addView(it) }
            } else {
                // Give the one editor under test the first focusable slot, even on small displays.
                fields.removeView(restart)
                fields.removeView(plain)
                fields.addView(selected)
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                replayEditor = selected
            }
        }
        setContentView(ScrollView(this).apply { addView(fields) })
        replayEditor?.requestFocus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val editor = replayEditor ?: return
        if (!hasFocus) return
        replayEditor = null
        editor.requestFocus()
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        val show = object : Runnable {
            var attempts = 0
            override fun run() {
                if (!editor.hasWindowFocus() || !editor.hasFocus()) return
                if (Build.VERSION.SDK_INT >= 30 && editor.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) return
                val requested = imm.showSoftInput(editor, 0)
                if (attempts == 0) Log.i("InputReplay", "Editor requested IME=$requested")
                if ((Build.VERSION.SDK_INT >= 30 || !requested) && ++attempts < 15) editor.postDelayed(this, 300L)
            }
        }
        editor.post(show)
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.N_MR1)
    private inner class MediaEditor(
        private val mime: String,
        private val reject: Boolean,
        label: String,
        private val advertise: Boolean = true
    ) : EditText(this@ImeTestActivity) {
        init {
            hint = label
            isSingleLine = true
        }

        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
            val base = super.onCreateInputConnection(outAttrs) ?: return null
            outAttrs.contentMimeTypes = if (advertise) arrayOf(mime) else null
            if (intent.hasExtra("fixture")) {
                outAttrs.fieldName = "media-" + intent.getIntExtra("fixture", -1)
                Log.i("InputReplay", "Opened test media connection")
            }
            return object : InputConnectionWrapper(base, false) {
                override fun commitContent(info: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
                    if (intent.hasExtra("fixture")) Log.i("InputReplay", "Editor received commitContent")
                    if (reject || !info.description.hasMimeType(mime)) {
                        result.text = "拒收 ${++rejected} 次"
                        return false
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    try {
                        info.requestPermission()
                        contentResolver.openInputStream(info.contentUri)?.use {
                            BitmapFactory.decodeStream(it, null, bounds)
                        }
                    } catch (_: Exception) {
                        result.text = "无法读取图片"
                        return false
                    } finally {
                        info.releasePermission()
                    }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        result.text = "无法识别图片"
                        return false
                    }
                    result.text = "已接收 ${++received} 张 · ${bounds.outWidth} × ${bounds.outHeight} · ${bounds.outMimeType}"
                    return true
                }
            }
        }
    }
}
