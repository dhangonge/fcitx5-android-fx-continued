/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.voice

import android.Manifest
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.lib.voice_asr.R
import org.fcitx.fcitx5.android.voice.engine.EngineLibrary
import org.fcitx.fcitx5.android.voice.engine.ModelCatalog
import org.fcitx.fcitx5.android.voice.engine.ModelDownloader
import org.fcitx.fcitx5.android.voice.engine.ModelInstaller
import org.fcitx.fcitx5.android.voice.engine.ModelKind
import org.fcitx.fcitx5.android.voice.engine.ModelStore
import org.fcitx.fcitx5.android.voice.engine.RemoteModel
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.startMargin
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.core.wrapInScrollView
import java.io.File
import java.util.Locale

/**
 * Install, pick and remove offline ASR models, grouped by the engine that can use
 * them (streaming transducer, or a whole-utterance model). Every row is
 * rebuilt on state changes; only the download progress line updates in place.
 *
 * Unpacking happens here rather than in a broadcast receiver: a 100 MB bzip2
 * archive outlives the few seconds a receiver gets. The download manager is
 * polled while the screen is visible, so a transfer that finishes with the screen
 * closed is unpacked the next time it opens.
 */
class VoiceAsrSettingsActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private var ticker: Job? = null

    /** Model waiting for the notification permission answer, then downloaded. */
    private var pendingDownload: RemoteModel? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val model = pendingDownload ?: return@registerForActivityResult
            pendingDownload = null
            // A refused notification only hides the progress notification; the
            // transfer itself does not need the permission.
            if (!granted) toast(getString(R.string.download_notification_denied))
            enqueue(model)
        }

    private val progressViews = mutableMapOf<String, TextView>()
    private val progressIndicators = mutableMapOf<String, LinearProgressIndicator>()
    private var pending: Map<String, Long> = emptyMap()

    private data class InstalledModel(
        val id: String,
        val dir: File,
        val kind: ModelKind,
    )

    private data class InstallerState(
        val installed: List<InstalledModel>,
        val activeStreaming: String?,
        val activeBatch: String?,
        val downloads: Map<String, Long>,
        val unpacking: Set<String>,
    )

    private val importModel =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val name = queryDisplayName(uri)
            lifecycleScope.launch {
                toast(getString(R.string.installing))
                val installed = withContext(Dispatchers.IO) {
                    runCatching {
                        ModelInstaller.importFromUri(this@VoiceAsrSettingsActivity, uri, name)
                    }.getOrNull()
                }
                toast(
                    if (installed == null) getString(R.string.import_failed)
                    else getString(R.string.import_succeeded, installed)
                )
                refreshAll()
            }
        }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            intent.getStringExtra(ModelInstaller.EXTRA_ERROR)?.let {
                toast("${getString(R.string.download_failed)}: $it")
            }
            refreshAll()
            installPendingArchives()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        enableEdgeToEdge()
        content = verticalLayout {
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }
        val toolbar = MaterialToolbar(this).apply {
            setBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface))
        }
        val appBar = AppBarLayout(this).apply {
            elevation = 0f
            addView(toolbar, AppBarLayout.LayoutParams(matchParent, dp(64)))
        }
        val scroll = content.wrapInScrollView().apply { isFillViewport = true }
        val root = verticalLayout {
            setBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface))
            add(appBar, lParams(matchParent, wrapContent))
            add(scroll, lParams(matchParent, 0) { weight = 1f })
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            view.updateLayoutParams<ViewGroup.LayoutParams> { height = dp(64) + bars.top }
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            content.updatePadding(left = dp(20) + bars.left, right = dp(20) + bars.right,
                bottom = dp(24) + maxOf(bars.bottom, ime.bottom))
            insets
        }
        setContentView(root)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        refreshAll()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(ModelInstaller.ACTION_MODEL_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ticker = lifecycleScope.launch {
            while (isActive) {
                updateProgress()
                drainMirrorDownloads()
                if (collectFinishedDownloads()) {
                    refreshAll()
                    installPendingArchives()
                }
                delay(500)
            }
        }
        installPendingArchives()
    }

    override fun onStop() {
        ticker?.cancel()
        ticker = null
        runCatching { unregisterReceiver(stateReceiver) }
        super.onStop()
    }

    private fun refreshAll() {
        lifecycleScope.launch {
            val state = withContext(Dispatchers.IO) {
                val streaming = ModelStore.streaming(this@VoiceAsrSettingsActivity)
                val batch = ModelStore.batch(this@VoiceAsrSettingsActivity)
                InstallerState(
                    installed = streaming.map { InstalledModel(it.id, it.dir, ModelKind.STREAMING) } +
                        batch.map { InstalledModel(it.id, it.dir, ModelKind.BATCH) },
                    activeStreaming = ModelStore.activeStreaming(this@VoiceAsrSettingsActivity)?.id,
                    activeBatch = ModelStore.activeBatch(this@VoiceAsrSettingsActivity)?.id,
                    downloads = ModelInstaller.pendingDownloads(this@VoiceAsrSettingsActivity),
                    unpacking = ModelInstaller.pendingArchives(this@VoiceAsrSettingsActivity)
                        .map { it.name }
                        .toSet(),
                )
            }
            render(state)
        }
    }

    private fun render(state: InstallerState) {
        pending = state.downloads
        progressViews.clear()
        progressIndicators.clear()
        content.removeAllViews()

        if (!EngineLibrary.isAvailable(this)) {
            content.addLabel(getString(R.string.engine_missing_hint), size = 13f, bottom = 10)
        }

        content.addLabel(
            if (state.activeStreaming != null) {
                getString(R.string.active_streaming, state.activeStreaming)
            } else {
                getString(R.string.active_streaming_none)
            },
            size = 15f,
            bottom = 2
        )
        content.addLabel(
            if (state.activeBatch != null) {
                getString(R.string.active_batch, state.activeBatch)
            } else {
                getString(R.string.active_batch_none)
            },
            size = 15f,
            bottom = 8
        )

        addInstalledSection(
            title = getString(R.string.streaming_section),
            state = state,
            kind = ModelKind.STREAMING,
        )
        addInstalledSection(
            title = getString(R.string.batch_section),
            state = state,
            kind = ModelKind.BATCH,
        )

        content.addHeader(getString(R.string.download_section))
        content.addLabel(getString(R.string.mirror_hint), size = 12f, dim = true, bottom = 8)
        ModelCatalog.all().forEach { remote ->
            val alreadyInstalled = state.installed.any { it.id == remote.id }
            val busy = ModelDownloader.isRunning(remote.id) ||
                state.downloads.containsKey(remote.id) ||
                state.unpacking.any { it.startsWith(remote.id) } ||
                isInstalling(remote.id)
            val column = verticalLayout {
                add(textView {
                    text = remote.label
                    textSize = 14f
                }, lParams(matchParent, wrapContent))
                val progress = textView {
                    textSize = 12f
                    alpha = 0.7f
                    visibility = View.GONE
                }
                progressViews[remote.id] = progress
                add(progress, lParams(matchParent, wrapContent))
                val indicator = LinearProgressIndicator(this@VoiceAsrSettingsActivity).apply {
                    isIndeterminate = true
                    visibility = if (busy) View.VISIBLE else View.GONE
                }
                progressIndicators[remote.id] = indicator
                add(indicator, lParams(matchParent, wrapContent) { topMargin = dp(8) })
                if (busy && state.downloads[remote.id] == null &&
                    !ModelDownloader.isRunning(remote.id)
                ) {
                    // Queued for unpacking or being unpacked right now; the
                    // download-progress text does not apply once the transfer is gone.
                    progress.text = getString(R.string.installing)
                    progress.visibility = View.VISIBLE
                }
                if (busy && state.downloads[remote.id] != null) {
                    // A stalled transfer (no route to the release CDN, which is the
                    // normal case behind a firewall) would otherwise keep the row
                    // busy forever with no way back.
                    add(materialButton {
                        text = getString(R.string.cancel_download)
                        setOnClickListener { cancelDownload(remote) }
                    }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                }
                if (!alreadyInstalled && !busy) {
                    if (remote.hasMirror) {
                        add(materialButton {
                            text = getString(
                                R.string.download_mirror, formatSize(remote.mirrorBytes)
                            )
                            setOnClickListener { startMirrorDownload(remote) }
                        }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                    }
                    add(materialButton {
                        text = getString(R.string.download_github, formatSize(remote.archiveBytes))
                        setOnClickListener { startDownload(remote) }
                    }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                }
            }
            content.addCard(column, bottom = 12)
        }

        content.addLabel(getString(R.string.imported_hint), size = 12f, dim = true, bottom = 8)
        content.addBlock(materialButton {
            text = getString(R.string.import_model)
            setOnClickListener { runCatching { importModel.launch(arrayOf("*/*")) } }
        }, top = 4)

        updateProgress()
    }

    private fun addInstalledSection(title: String, state: InstallerState, kind: ModelKind) {
        content.addHeader(title)
        val models = state.installed.filter { it.kind == kind }
        if (models.isEmpty()) {
            content.addLabel("—", size = 14f, dim = true, bottom = 8)
            return
        }
        val activeId = if (kind == ModelKind.STREAMING) state.activeStreaming else state.activeBatch
        models.forEach { model ->
            val column = verticalLayout {
                add(textView {
                    text = model.id
                    textSize = 16f
                }, lParams(matchParent, wrapContent))
                add(horizontalLayout {
                    add(materialButton {
                        text = getString(if (activeId == model.id) R.string.in_use else R.string.use)
                        isEnabled = activeId != model.id
                        setOnClickListener {
                            setActive(kind, model.id)
                            refreshAll()
                        }
                    }, lParams(0, wrapContent) { weight = 1f })
                    add(materialButton {
                        text = getString(R.string.voice_model_delete)
                        setOnClickListener { confirmDelete(model) }
                    }, lParams(0, wrapContent) { weight = 1f; startMargin = dp(8) })
                }, lParams(matchParent, wrapContent) { topMargin = dp(8) })
            }
            content.addCard(column, bottom = 8, selected = activeId == model.id)
        }
    }

    private fun setActive(kind: ModelKind, id: String) {
        when (kind) {
            ModelKind.STREAMING -> ModelStore.setActiveStreaming(this, id)
            ModelKind.BATCH -> ModelStore.setActiveBatch(this, id)
        }
    }

    /**
     * The mirror needs no notification permission and no download-manager row: it
     * streams the weight files straight into the model directory.
     */
    private fun startMirrorDownload(remote: RemoteModel) {
        ModelDownloader.start(this, remote)
        refreshAll()
    }

    private fun drainMirrorDownloads() {
        val results = ModelDownloader.drainFinished()
        if (results.isEmpty()) return
        results.forEach { snapshot ->
            val error = snapshot.error
            toast(
                if (error == null) getString(R.string.download_succeeded, snapshot.modelId)
                else "${getString(R.string.download_failed)}: $error"
            )
        }
        refreshAll()
    }

    private fun startDownload(remote: RemoteModel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = remote
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        enqueue(remote)
    }

    private fun enqueue(remote: RemoteModel) {
        runCatching { ModelInstaller.enqueueDownload(this, remote) }
            .onSuccess { refreshAll() }
            .onFailure { toast("${getString(R.string.download_failed)}: ${it.message}") }
    }

    private fun cancelDownload(remote: RemoteModel) {
        val downloadId = pending[remote.id] ?: return
        runCatching { getSystemService(DownloadManager::class.java).remove(downloadId) }
        ModelInstaller.forgetDownload(this, downloadId)
        refreshAll()
    }

    private fun updateProgress() {
        val manager = getSystemService(DownloadManager::class.java)
        pending.forEach { (modelId, downloadId) ->
            val view = progressViews[modelId] ?: return@forEach
            val text = runCatching {
                manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val status =
                        cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val done = cursor.getLong(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    )
                    val total = cursor.getLong(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    )
                    updateIndicator(modelId, done, total,
                        installing = status == DownloadManager.STATUS_SUCCESSFUL)
                    when (status) {
                        DownloadManager.STATUS_FAILED -> getString(R.string.download_failed)
                        DownloadManager.STATUS_SUCCESSFUL -> getString(R.string.installing)
                        else -> progressText(done, total)
                    }
                }
            }.getOrNull()
            if (text != null) {
                view.text = text
                view.visibility = View.VISIBLE
            }
        }
        // Mirror transfers win over a download-manager row for the same model; the
        // two can never run at once anyway.
        progressViews.forEach { (modelId, view) ->
            val snapshot = ModelDownloader.snapshot(modelId)?.takeIf { it.running } ?: return@forEach
            updateIndicator(modelId, snapshot.done, snapshot.total)
            view.text = progressText(snapshot.done, snapshot.total)
            view.visibility = View.VISIBLE
        }
    }

    private fun updateIndicator(modelId: String, done: Long, total: Long, installing: Boolean = false) {
        progressIndicators[modelId]?.apply {
            val indeterminate = installing || total <= 0
            if (isIndeterminate != indeterminate) {
                // ProgressBar cannot switch to indeterminate while visible.
                visibility = View.INVISIBLE
                isIndeterminate = indeterminate
            }
            if (!indeterminate) setProgressCompat((done * 100 / total).coerceIn(0, 100).toInt(), true)
            visibility = View.VISIBLE
        }
    }

    private fun progressText(done: Long, total: Long): String = getString(
        R.string.downloading,
        if (total > 0) "${(done * 100 / total).coerceIn(0, 100)}%" else formatSize(done)
    )

    /**
     * Drops transfers the download manager no longer runs.
     *
     * The settings screen cannot rely on `ACTION_DOWNLOAD_COMPLETE`: the download
     * provider is a different uid, so a non-exported receiver never sees it, and a
     * finished transfer would keep its row on "installing" forever. Polling the
     * status reaches the same conclusion within one tick.
     */
    private suspend fun collectFinishedDownloads(): Boolean {
        val running = pending
        if (running.isEmpty()) return false
        val finished = withContext(Dispatchers.IO) {
            running.filterValues { id ->
                !ModelInstaller.isRunning(
                    ModelInstaller.downloadStatus(this@VoiceAsrSettingsActivity, id)
                )
            }.values
        }
        if (finished.isEmpty()) return false
        withContext(Dispatchers.IO) {
            finished.forEach { ModelInstaller.forgetDownload(this@VoiceAsrSettingsActivity, it) }
        }
        return true
    }

    /**
     * Unpacks archives that the download manager already finished. Runs here (and
     * not in a broadcast receiver) because extraction easily outlives the few
     * seconds a receiver is allowed to live.
     */
    private fun installPendingArchives() {
        // A transfer that is still running has already created its target file, and
        // a truncated bzip2 stream would only fail and delete it under the download.
        val inFlight = ModelInstaller.pendingDownloads(this).keys
        ModelInstaller.pendingArchives(this)
            .filterNot { archive -> inFlight.any { archive.name.startsWith(it) } }
            .forEach { archive ->
            val modelId =
                ModelCatalog.all().firstOrNull { archive.name.startsWith(it.id) }?.id
                    ?: archive.name
            if (!markInstalling(modelId, archive.name)) return@forEach
            lifecycleScope.launch {
                // Cleared in `finally`: a cancelled coroutine (the screen going away
                // mid-unpack) must not leave the model permanently "installing".
                var installed: String? = null
                try {
                    installed = withContext(Dispatchers.IO) {
                        runCatching {
                            ModelInstaller.installArchive(this@VoiceAsrSettingsActivity, archive)
                        }.getOrNull()
                    }
                } finally {
                    clearInstalling(modelId, archive.name)
                }
                toast(
                    if (installed == null) getString(R.string.import_failed)
                    else getString(R.string.import_succeeded, installed)
                )
                refreshAll()
            }
        }
    }

    private fun confirmDelete(model: InstalledModel) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.delete_confirm_message, model.id))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.voice_model_delete) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        ModelStore.delete(this@VoiceAsrSettingsActivity, model.dir)
                    }
                    refreshAll()
                }
            }
            .show()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index < 0) null else cursor.getString(index)
        }
    }.getOrNull()

    private fun formatSize(bytes: Long): String =
        getString(R.string.model_size, String.format(Locale.ROOT, "%.1f", bytes / 1024.0 / 1024.0))

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun LinearLayout.addHeader(title: String) = addLabel(
        title, size = 16f, top = 12, bottom = 8
    )

    private fun LinearLayout.addLabel(
        label: String,
        size: Float,
        top: Int = 0,
        bottom: Int = 0,
        dim: Boolean = false,
    ) = addBlock(textView {
        text = label
        textSize = size
        if (dim) alpha = 0.7f
    }, top = top, bottom = bottom)

    private fun materialButton(init: MaterialButton.() -> Unit): MaterialButton =
        MaterialButton(this).apply {
            minimumHeight = dp(48)
            init()
        }

    private fun LinearLayout.addCard(view: View, bottom: Int, selected: Boolean = false) {
        val card = MaterialCardView(context).apply {
            radius = dp(20).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this,
                if (selected) com.google.android.material.R.attr.colorSecondaryContainer
                else com.google.android.material.R.attr.colorSurfaceContainerHigh))
            setContentPadding(dp(16), dp(16), dp(16), dp(16))
            addView(view)
        }
        addBlock(card, bottom = bottom)
    }

    private fun LinearLayout.addBlock(view: View, top: Int = 0, bottom: Int = 0) {
        add(view, lParams(matchParent, wrapContent) {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        })
    }

    private companion object {
        /**
         * Archive names with an unpacking run in flight. Static so a rotation does
         * not start a second extraction of the same 100 MB file.
         */
        private val installing = mutableSetOf<Pair<String, String>>()

        private fun isInstalling(modelId: String): Boolean = synchronized(installing) {
            installing.any { it.first == modelId }
        }

        private fun markInstalling(modelId: String, archive: String): Boolean =
            synchronized(installing) {
                if (installing.any { it.second == archive }) return false
                installing.add(modelId to archive)
                true
            }

        private fun clearInstalling(modelId: String, archive: String) {
            synchronized(installing) { installing.remove(modelId to archive) }
        }
    }
}
