/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.input.clipboard.ClipboardContentCommitter
import org.fcitx.fcitx5.android.input.clipboard.ClipboardPasteResult
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class LegacyClipboardTest {
    @Test
    fun privateCommandGrantsOnlyUntilFinishOrRejection() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(Build.VERSION.SDK_INT in 23..24 && args.getString("isolatedIme") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val recipient = requireNotNull(args.getString("editorPackage"))
        val packages = context.packageManager
        val uid = packages.getApplicationInfo(recipient, 0).uid
        require(uid != Process.myUid() && packages.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH)
        val bytes = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }
        val uri = ClipboardUriStore.saveIncoming(context, "legacy.png", bytes.toByteArray())
        val entry = ClipboardEntry(text = uri.toString(), attachment = true, type = "image/png")
        val committer = ClipboardContentCommitter(context)
        fun granted(flags: Int) = context.checkUriPermission(uri, -1, uid, flags) == PackageManager.PERMISSION_GRANTED
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        try {
            withContext(Dispatchers.Main) {
                val editor = EditText(context)
                val info = EditorInfo()
                val base = requireNotNull(editor.onCreateInputConnection(info))
                info.packageName = recipient
                var accept = false
                var calls = 0
                val connection = object : InputConnectionWrapper(base, false) {
                    override fun performPrivateCommand(action: String, data: Bundle?): Boolean {
                        assertTrue(action.endsWith("COMMIT_CONTENT"))
                        assertTrue(granted(read))
                        assertFalse(granted(Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                        calls++
                        return accept
                    }
                }
                suspend fun paste() = committer.paste(entry, info, connection) { true }
                assertFalse(granted(read))
                assertEquals(ClipboardPasteResult.Unsupported, paste())
                assertEquals(0, calls)
                assertFalse(granted(read))
                EditorInfoCompat.setContentMimeTypes(info, arrayOf("image/*"))
                assertEquals(ClipboardPasteResult.Rejected, paste())
                assertFalse(granted(read))
                accept = true
                assertEquals(ClipboardPasteResult.Committed, paste())
                assertTrue(granted(read))
                accept = false
                assertEquals(ClipboardPasteResult.Rejected, paste())
                assertTrue(granted(read)) // The earlier accepted paste still needs its grant.
                committer.finishInput()
                assertFalse(granted(read))
                assertEquals(3, calls)
                assertTrue(editor.text.isEmpty())
                Log.i("InputReplay", "Legacy read grant verified on API ${Build.VERSION.SDK_INT}")
                Unit
            }
        } finally {
            committer.finishInput()
            context.contentResolver.delete(uri, null, null)
        }
    }
}
