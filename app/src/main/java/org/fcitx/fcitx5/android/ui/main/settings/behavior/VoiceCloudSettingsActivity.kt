/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.voice.VoiceAsrProviders
import org.fcitx.fcitx5.android.input.voice.cloud.CloudEndpoint
import org.fcitx.fcitx5.android.input.voice.cloud.CloudService
import org.fcitx.fcitx5.android.input.voice.cloud.VoiceCloudStore
import splitties.dimensions.dp

class VoiceCloudSettingsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var busy = false
    private val prefs get() = AppPrefs.getInstance().keyboard
    private val previousProvider get() = getSharedPreferences("voice_provider_selection", MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        content = column().apply { setPadding(dp(20), dp(12), dp(20), dp(24)) }
        val toolbar = MaterialToolbar(this).apply {
            setTitle(R.string.voice_cloud_title)
            setBackgroundColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface))
        }
        val scroll = ScrollView(this).apply { addView(content) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        setContentView(root)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        refresh()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.label(value: CharSequence, heading: Boolean = false): TextView =
        TextView(this@VoiceCloudSettingsActivity).apply {
            text = value
            textSize = if (heading) 20f else 16f
            if (heading) {
                setPadding(0, dp(20), 0, dp(4))
                setTypeface(typeface, Typeface.BOLD)
                ViewCompat.setAccessibilityHeading(this, true)
            }
            this@label.addView(this)
        }

    private fun LinearLayout.action(id: Int, click: () -> Unit) {
        addView(Button(this@VoiceCloudSettingsActivity, null, android.R.attr.borderlessButtonStyle).apply {
            setText(id)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { if (!busy) click() }
        })
    }

    private fun titleId(service: CloudService) = if (service == CloudService.ASR)
        R.string.voice_cloud_asr else R.string.voice_cloud_correction

    private fun refresh() = runAction { renderServices() }

    private suspend fun renderServices() {
        val endpoints = withContext(Dispatchers.IO) {
            CloudService.values().associateWith { service ->
                try { VoiceCloudStore.read(applicationContext, service) to false }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null to true }
            }
        }
        content.removeAllViews()
        content.label(getString(R.string.voice_cloud_intro))
        endpoints.forEach { (service, result) ->
            addSection(service, result.first, result.second)
        }
    }

    private fun addSection(service: CloudService, endpoint: CloudEndpoint?, unreadable: Boolean) = with(content) {
        val asr = service == CloudService.ASR
        val selected = !asr || prefs.preferredVoiceInput.getValue() == VoiceAsrProviders.CLOUD_ID
        val active = endpoint?.enabled == true && selected
        label(getString(titleId(service)), heading = true)
        label(getString(if (asr) R.string.voice_cloud_asr_info else R.string.voice_cloud_correction_info))
        val status = if (unreadable) getString(R.string.voice_cloud_error) else if (endpoint == null) getString(R.string.voice_cloud_not_configured) else
            listOf(getString(when {
                active -> R.string.voice_cloud_on
                endpoint.enabled -> R.string.voice_cloud_allowed_not_selected
                else -> R.string.voice_cloud_off
            }),
                endpoint.baseUrl.toHttpUrlOrNull()?.host, endpoint.model).filterNotNull().joinToString(" · ")
        label(status).setPadding(0, dp(8), 0, 0)
        if (endpoint != null) {
            if (!active) action(if (asr) R.string.voice_cloud_use_asr else R.string.voice_cloud_use_correction) {
                confirmEnable(service, endpoint)
            }
            if (endpoint.enabled) action(R.string.voice_cloud_disable) { persist(service, endpoint, enabled = false) }
        }
        action(R.string.voice_cloud_edit) { edit(service, endpoint) }
        if (endpoint != null || unreadable || (asr && selected)) action(R.string.voice_cloud_remove) {
            MaterialAlertDialogBuilder(this@VoiceCloudSettingsActivity).setMessage(R.string.voice_cloud_remove_prompt)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.voice_cloud_remove) { _, _ -> persist(service, null, false) }.show()
        }
    }

    private fun confirmEnable(service: CloudService, endpoint: CloudEndpoint) {
        val prompt = if (service == CloudService.ASR) R.string.voice_cloud_asr_consent else R.string.voice_cloud_correction_consent
        MaterialAlertDialogBuilder(this).setTitle(titleId(service)).setMessage(getString(prompt, endpoint.baseUrl))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.voice_cloud_agree) { _, _ -> persist(service, endpoint, enabled = true) }.show()
    }

    private fun persist(service: CloudService, endpoint: CloudEndpoint?, enabled: Boolean, edited: Boolean = false) {
        runAction {
            withContext(Dispatchers.IO) {
                if (endpoint == null) VoiceCloudStore.clear(applicationContext, service) else
                    VoiceCloudStore.save(applicationContext, service,
                        CloudEndpoint(endpoint.baseUrl, endpoint.model, endpoint.apiKey, enabled))
            }
            if (service == CloudService.ASR) {
                val pref = prefs.preferredVoiceInput
                if (enabled && pref.getValue() != VoiceAsrProviders.CLOUD_ID) {
                    previousProvider.edit().putString("previous", pref.getValue()).apply()
                    pref.setValue(VoiceAsrProviders.CLOUD_ID)
                } else if (!enabled && pref.getValue() == VoiceAsrProviders.CLOUD_ID) {
                    pref.setValue(previousProvider.getString("previous", "").orEmpty())
                    previousProvider.edit().remove("previous").apply()
                }
            }
            if (edited) toast(R.string.voice_cloud_save_off)
            if (enabled && service == CloudService.ASR && !prefs.showVoiceInputButton.getValue()) {
                toast(R.string.voice_cloud_toolbar_hint)
            }
            renderServices()
        }
    }

    private fun LinearLayout.field(labelId: Int, value: String, type: Int): EditText {
        val caption = label(getString(labelId))
        return EditText(this@VoiceCloudSettingsActivity).apply {
            id = View.generateViewId()
            caption.labelFor = id
            inputType = type
            setSingleLine(true)
            isSaveEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(value)
            this@field.addView(this)
        }
    }

    private fun edit(service: CloudService, current: CloudEndpoint?) {
        val asr = service == CloudService.ASR
        val form = column().apply { setPadding(dp(24), dp(8), dp(24), dp(8)) }
        form.label(getString(if (asr) R.string.voice_cloud_asr_help else R.string.voice_cloud_correction_help))
        val url = form.field(R.string.voice_cloud_url, current?.baseUrl ?: if (asr) "https://api.openai.com/v1" else "https://api.deepseek.com",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val model = form.field(R.string.voice_cloud_model, current?.model ?: if (asr) "whisper-1" else "deepseek-flash",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val key = form.field(R.string.voice_cloud_key, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        if (current != null) key.setHint(R.string.voice_cloud_keep_key)
        val dialog = MaterialAlertDialogBuilder(this).setTitle(titleId(service))
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(R.string.voice_cloud_save, null).setNegativeButton(android.R.string.cancel, null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { key.text?.clear() }
        dialog.setOnShowListener {
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                when (val result = validateCloudForm(url.text.toString(), model.text.toString(), key.text.toString(), current)) {
                    CloudFormResult.Invalid.URL -> { url.error = getString(R.string.voice_cloud_url_error); url.requestFocus() }
                    CloudFormResult.Invalid.MODEL -> { model.error = getString(R.string.voice_cloud_model_error); model.requestFocus() }
                    CloudFormResult.Invalid.KEY -> { key.error = getString(R.string.voice_cloud_key_error); key.requestFocus() }
                    is CloudFormResult.Ready -> {
                        persist(service, result.endpoint, enabled = false, edited = true)
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try { action() } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { toast(R.string.voice_cloud_error) }
            finally { busy = false }
        }
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()
}
