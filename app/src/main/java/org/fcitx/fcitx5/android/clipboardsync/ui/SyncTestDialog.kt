/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.app.Dialog
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.SyncTarget
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient

internal class SyncTestRun(private val scope: CoroutineScope) {
    sealed interface State {
        data object Ready : State
        data object Running : State
        data object Success : State
        class Failed(val reason: String?) : State
    }

    private val status = MutableStateFlow<State>(State.Ready)
    val state = status.asStateFlow()

    fun start(operation: () -> Unit) {
        if (state.value == State.Running || state.value == State.Success) return
        status.value = State.Running
        scope.launch {
            status.value = try {
                withContext(Dispatchers.IO) { operation() }
                State.Success
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                State.Failed(error.message)
            }
        }
    }
}

internal class SyncTestModel : ViewModel() {
    var target: SyncTarget? = null
    var text = ""
    var file: Uri? = null
    val request = SyncTestRun(viewModelScope)

    fun start(context: Context, push: Boolean) {
        val destination = target ?: return
        val app = context.applicationContext
        val content = text.trim()
        val attachment = file
        request.start {
            with(destination) {
                if (push) {
                    SyncClient.putClipboard(
                        app, address, username, password, backend, content, attachment = attachment
                    )
                } else {
                    SyncClient.testConnection(address, username, password, backend).getOrThrow()
                }
            }
        }
    }
}

class SyncTestDialog : DialogFragment() {
    private val model by viewModels<SyncTestModel>()
    private val push get() = requireArguments().getBoolean(PUSH)
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) selectFile(uri)
    }

    private fun currentTarget() =
        SyncTarget.read(PreferenceManager.getDefaultSharedPreferences(requireContext()).all)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A rotation keeps the job. Restoring a task after process death must never resend it.
        if (savedInstanceState == null) {
            model.target = currentTarget()
            if (!push) model.start(requireContext(), push = false)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.request.state.collect { render(it) }
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val builder = MaterialAlertDialogBuilder(context)
        if (!push) {
            return builder.setTitle(R.string.testing_connection)
                .setMessage(getString(R.string.connecting_to, model.target?.address.orEmpty()))
                .setPositiveButton(android.R.string.ok, null)
                .create()
        }
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_test_push, null)
        view.findViewById<EditText>(R.id.test_push_text_edit).apply {
            setText(model.text)
            doAfterTextChanged { model.text = it.toString() }
        }
        view.findViewById<Button>(R.id.test_push_pick_file_button).setOnClickListener {
            val imagesOnly = model.target?.backend == SyncClient.ServerBackend.ONECLIP
            pickFile.launch(arrayOf(if (imagesOnly) "image/*" else "*/*"))
        }
        view.findViewById<Button>(R.id.test_push_clear_file_button).setOnClickListener {
            selectFile(null)
        }
        return builder.setTitle(R.string.local_test_push)
            .setView(view)
            .setPositiveButton(R.string.local_test_push_send, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        if (!push) return
        selectFile(model.file)
        val alert = requireDialog() as AlertDialog
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            when {
                model.target?.matches(currentTarget()) != true -> dismiss()
                model.file == null && model.text.isBlank() ->
                    Toast.makeText(requireContext(), R.string.local_test_push_empty, Toast.LENGTH_SHORT).show()
                else -> model.start(requireContext(), push = true)
            }
        }
    }

    private fun selectFile(uri: Uri?) {
        model.file = uri
        val label = dialog?.findViewById<TextView>(R.id.test_push_selected_file) ?: return
        dialog?.findViewById<Button>(R.id.test_push_clear_file_button)?.isEnabled =
            uri != null && model.request.state.value != SyncTestRun.State.Running
        if (uri == null) {
            label.setText(R.string.local_test_push_no_file)
            return
        }
        label.text = getString(R.string.local_test_push_file_selected, uri.lastPathSegment.orEmpty())
        val app = requireContext().applicationContext
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { SyncClient.getFileName(app, uri) }
            if (model.file == uri && isAdded && name != null) {
                label.text = getString(R.string.local_test_push_file_selected, name)
            }
        }
    }

    private fun render(state: SyncTestRun.State) {
        if (model.target?.matches(currentTarget()) != true) {
            dismiss()
            return
        }
        if (state == SyncTestRun.State.Success) {
            val message = if (push) R.string.local_test_push_success else R.string.connection_success
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
            dismiss()
            return
        }
        val alert = requireDialog() as AlertDialog
        val running = state == SyncTestRun.State.Running
        val error = (state as? SyncTestRun.State.Failed)?.let { it.reason ?: getString(R.string.unknown_error) }
        val address = model.target?.address.orEmpty()
        isCancelable = !running
        alert.getButton(AlertDialog.BUTTON_POSITIVE).isVisible = !running
        if (!push) {
            alert.setTitle(if (running) R.string.testing_connection else R.string.connection_failed)
            alert.setMessage(error ?: getString(R.string.connecting_to, address))
            return
        }
        val title = when {
            running -> R.string.local_test_push_running
            error != null -> R.string.local_test_push_failed
            else -> R.string.local_test_push
        }
        alert.setTitle(title)
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).isVisible = !running
        alert.findViewById<EditText>(R.id.test_push_text_edit)?.isEnabled = !running
        alert.findViewById<Button>(R.id.test_push_pick_file_button)?.isEnabled = !running
        alert.findViewById<Button>(R.id.test_push_clear_file_button)?.isEnabled = !running && model.file != null
        val hint = error ?: getString(R.string.local_test_push_hint)
        alert.findViewById<TextView>(R.id.test_push_hint)?.text = "$address\n$hint"
    }

    companion object {
        private const val PUSH = "push"

        fun newInstance(push: Boolean) = SyncTestDialog().apply {
            arguments = bundleOf(PUSH to push)
        }
    }
}
