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
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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
import splitties.views.dsl.core.button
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
    private var progressJob: Job? = null
    private lateinit var contentScroll: ScrollView
    private var catalogKind: ModelKind? = null
    private val githubSources = mutableSetOf<String>()
    private val failedModels = mutableSetOf<String>()
    private val cancelledModels = mutableSetOf<String>()
    private var lastRendered: InstallerState? = null
    private var lastFilter: ModelKind? = null
    private var restoredScroll = 0
    private var refreshGeneration = 0L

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
        val running: Set<String>,
        val engineAvailable: Boolean,
        val failures: Set<String>,
    )

    private val importModel =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch {
                val name = withContext(Dispatchers.IO) { queryDisplayName(uri) }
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
        enableEdgeToEdge()
        supportActionBar?.title = getString(R.string.voice_settings_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        catalogKind = savedInstanceState?.getString("catalogKind")?.let { value -> ModelKind.entries.firstOrNull { it.name == value } }
        githubSources.addAll(savedInstanceState?.getStringArrayList("githubSources").orEmpty())
        failedModels.addAll(savedInstanceState?.getStringArrayList("failedModels").orEmpty())
        cancelledModels.addAll(savedInstanceState?.getStringArrayList("cancelledModels").orEmpty())
        restoredScroll = savedInstanceState?.getInt("modelScroll") ?: 0
        pendingDownload = savedInstanceState?.getString("pendingDownload")?.let { id -> ModelCatalog.all().firstOrNull { it.id == id } }
        content = verticalLayout {
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }
        contentScroll = content.wrapInScrollView()
        val root = verticalLayout {
            add(horizontalLayout {
                add(button {
                    text = getString(R.string.voice_local_models)
                    isSelected = true
                    isEnabled = false
                }, lParams(0, wrapContent) { weight = 1f })
                add(button {
                    text = getString(R.string.voice_online_services)
                    setOnClickListener {
                        runCatching {
                            startActivity(Intent().setClassName(packageName, "org.fcitx.fcitx5.android.ui.main.settings.behavior.VoiceCloudSettingsActivity"))
                        }.onFailure { toast(getString(R.string.voice_online_unavailable)) }
                    }
                }, lParams(0, wrapContent) { weight = 1f })
            }, lParams(matchParent, wrapContent))
            add(contentScroll, lParams(matchParent, 0) { weight = 1f })
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        refreshAll()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("catalogKind", catalogKind?.name)
        outState.putStringArrayList("githubSources", ArrayList(githubSources))
        outState.putStringArrayList("failedModels", ArrayList(failedModels))
        outState.putStringArrayList("cancelledModels", ArrayList(cancelledModels))
        outState.putInt("modelScroll", contentScroll.scrollY)
        outState.putString("pendingDownload", pendingDownload?.id)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        refreshAll()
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
        progressJob?.cancel()
        progressJob = null
        runCatching { unregisterReceiver(stateReceiver) }
        super.onStop()
    }

    private fun refreshAll() {
        val generation = ++refreshGeneration
        val failures = failedModels.toSet()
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
                    running = ModelCatalog.all().filter { ModelDownloader.isRunning(it.id) || isInstalling(it.id) }.map { it.id }.toSet(),
                    engineAvailable = EngineLibrary.isAvailable(this@VoiceAsrSettingsActivity),
                    failures = failures,
                )
            }
            if (generation == refreshGeneration) render(state)
        }
    }

    private fun render(state: InstallerState) {
        pending = state.downloads
        if (state == lastRendered && catalogKind == lastFilter) return
        lastRendered = state
        lastFilter = catalogKind
        val scroll = maxOf(contentScroll.scrollY, restoredScroll)
        restoredScroll = 0
        progressViews.clear()
        content.removeAllViews()

        if (!state.engineAvailable) {
            content.addLabel(getString(R.string.engine_missing_hint), size = 13f, bottom = 10)
        }

        content.addLabel(
            if (state.activeStreaming != null) {
                getString(R.string.active_streaming, modelLabel(state.activeStreaming))
            } else {
                getString(R.string.active_streaming_none)
            },
            size = 15f,
            bottom = 2
        )
        content.addLabel(
            if (state.activeBatch != null) {
                getString(R.string.active_batch, modelLabel(state.activeBatch))
            } else {
                getString(R.string.active_batch_none)
            },
            size = 15f,
            bottom = 8
        )

        content.addHeader(getString(R.string.voice_my_models))
        content.addBlock(button {
            text = getString(R.string.import_model)
            setOnClickListener { runCatching { importModel.launch(arrayOf("*/*")) } }
        })
        content.addLabel(getString(R.string.imported_hint), size = 12f, dim = true, bottom = 8)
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
        val kinds = listOf(null, ModelKind.STREAMING, ModelKind.BATCH)
        val labels = arrayOf(getString(R.string.voice_filter_all), getString(R.string.streaming_section), getString(R.string.batch_section))
        content.addBlock(button {
            text = getString(R.string.voice_filter_label, labels[kinds.indexOf(catalogKind)])
            setOnClickListener {
                AlertDialog.Builder(this@VoiceAsrSettingsActivity)
                    .setTitle(R.string.voice_filter_title)
                    .setSingleChoiceItems(labels, kinds.indexOf(catalogKind)) { dialog, selected ->
                        catalogKind = kinds[selected]
                        dialog.dismiss()
                        render(state)
                    }.show()
            }
        })
        VoiceModelPageCatalog.downloadable(ModelCatalog.all(), state.installed.map { it.id }.toSet(), catalogKind).forEach { remote ->
            val alreadyInstalled = state.installed.any { it.id == remote.id }
            val busy = remote.id in state.running ||
                state.downloads.containsKey(remote.id) ||
                state.unpacking.any { it.startsWith(remote.id) } ||
                isInstalling(remote.id)
            val column = verticalLayout {
                add(textView {
                    text = remote.label
                    textSize = 14f
                }, lParams(matchParent, wrapContent))
                if (remote.id in state.failures) addLabel(getString(R.string.voice_download_retry_hint), size = 13f, bottom = 4)
                val progress = textView {
                    textSize = 12f
                    alpha = 0.7f
                    visibility = View.GONE
                }
                progressViews[remote.id] = progress
                add(progress, lParams(matchParent, wrapContent))
                if (busy && state.downloads[remote.id] == null &&
                    !ModelDownloader.isRunning(remote.id)
                ) {
                    // Queued for unpacking or being unpacked right now; the
                    // download-progress text does not apply once the transfer is gone.
                    progress.text = getString(R.string.installing)
                    progress.visibility = View.VISIBLE
                }
                if (busy && (state.downloads[remote.id] != null || ModelDownloader.isRunning(remote.id))) {
                    // A stalled transfer (no route to the release CDN, which is the
                    // normal case behind a firewall) would otherwise keep the row
                    // busy forever with no way back.
                    add(button {
                        text = getString(R.string.cancel_download)
                        setOnClickListener { cancelDownload(remote) }
                    }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                }
                if (!alreadyInstalled && !busy) {
                    val source = textView { textSize = 13f }
                    fun updateSource() {
                        val github = !VoiceModelPageCatalog.usesMirror(remote, remote.id in githubSources)
                        source.text = getString(R.string.voice_source_size,
                            getString(if (github) R.string.voice_source_github else R.string.voice_source_mirror),
                            formatSize(VoiceModelPageCatalog.downloadBytes(remote, remote.id in githubSources)))
                    }
                    updateSource()
                    add(source, lParams(matchParent, wrapContent))
                    if (remote.hasMirror) add(button {
                        text = getString(R.string.voice_change_source)
                        contentDescription = "${getString(R.string.voice_change_source)}：${remote.label}"
                        setOnClickListener {
                            AlertDialog.Builder(this@VoiceAsrSettingsActivity)
                                .setTitle(R.string.voice_change_source)
                                .setSingleChoiceItems(arrayOf(
                                    getString(R.string.voice_source_size, getString(R.string.voice_source_mirror), formatSize(remote.mirrorBytes)),
                                    getString(R.string.voice_source_size, getString(R.string.voice_source_github), formatSize(remote.archiveBytes))
                                ), if (remote.id in githubSources) 1 else 0) { dialog, selected ->
                                    if (selected == 1) githubSources.add(remote.id) else githubSources.remove(remote.id)
                                    updateSource()
                                    dialog.dismiss()
                                }.show()
                        }
                    }, lParams(wrapContent, wrapContent))
                    add(button {
                        text = getString(if (remote.id in state.failures) R.string.voice_retry_download else R.string.voice_download_model)
                        contentDescription = "$text：${remote.label}"
                        setOnClickListener {
                            isEnabled = false
                            failedModels.remove(remote.id)
                            cancelledModels.remove(remote.id)
                            if (VoiceModelPageCatalog.usesMirror(remote, remote.id in githubSources)) startMirrorDownload(remote)
                            else startDownload(remote)
                        }
                    }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                }
            }
            content.addBlock(column, bottom = 12)
        }

        contentScroll.post { contentScroll.scrollTo(0, scroll) }
        updateProgress()
    }

    private fun addInstalledSection(title: String, state: InstallerState, kind: ModelKind) {
        content.addHeader(title)
        val models = state.installed.filter { it.kind == kind }
        if (models.isEmpty()) {
            content.addLabel(getString(R.string.voice_no_models), size = 14f, dim = true, bottom = 8)
            return
        }
        val activeId = if (kind == ModelKind.STREAMING) state.activeStreaming else state.activeBatch
        models.forEach { model ->
            val row = verticalLayout {
                add(textView {
                    text = modelLabel(model.id)
                    textSize = 14f
                }, lParams(matchParent, wrapContent))
                add(horizontalLayout {
                    add(button {
                        text = getString(if (activeId == model.id) R.string.in_use else R.string.use)
                        isEnabled = activeId != model.id
                        setOnClickListener {
                            setActive(kind, model.id)
                        }
                    }, lParams(wrapContent, wrapContent) { startMargin = dp(8) })
                    add(android.widget.Button(this@VoiceAsrSettingsActivity, null, android.R.attr.borderlessButtonStyle).apply {
                        text = getString(R.string.voice_model_delete)
                        minHeight = dp(48)
                        contentDescription = getString(R.string.voice_delete_model_label, modelLabel(model.id))
                        setOnClickListener { confirmDelete(model) }
                    }, lParams(wrapContent, wrapContent))
                }, lParams(matchParent, wrapContent))
            }
            content.addBlock(row, bottom = 8)
        }
    }

    private fun setActive(kind: ModelKind, id: String) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                when (kind) {
                    ModelKind.STREAMING -> ModelStore.setActiveStreaming(this@VoiceAsrSettingsActivity, id)
                    ModelKind.BATCH -> ModelStore.setActiveBatch(this@VoiceAsrSettingsActivity, id)
                }
            }
            refreshAll()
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
            if (cancelledModels.remove(snapshot.modelId)) return@forEach
            val error = snapshot.error
            if (error != null) failedModels.add(snapshot.modelId) else failedModels.remove(snapshot.modelId)
            toast(
                if (error == null) getString(R.string.download_succeeded, modelLabel(snapshot.modelId))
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
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { ModelInstaller.enqueueDownload(this@VoiceAsrSettingsActivity, remote) } }
            result.onSuccess { refreshAll() }
                .onFailure {
                    failedModels.add(remote.id)
                    toast("${getString(R.string.download_failed)}: ${it.message}")
                    refreshAll()
                }
        }
    }

    private fun cancelDownload(remote: RemoteModel) {
        if (ModelDownloader.isRunning(remote.id)) {
            cancelledModels.add(remote.id)
            ModelDownloader.cancel(remote.id)
            refreshAll()
            return
        }
        val downloadId = pending[remote.id] ?: return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { getSystemService(DownloadManager::class.java).remove(downloadId) }
                ModelInstaller.forgetDownload(this@VoiceAsrSettingsActivity, downloadId)
            }
            refreshAll()
        }
    }

    private fun updateProgress() {
        if (progressJob?.isActive == true) return
        val downloads = pending.toMap()
        val visibleIds = progressViews.keys.toSet()
        val generation = refreshGeneration
        progressJob = lifecycleScope.launch {
            val texts = withContext(Dispatchers.IO) {
                val manager = getSystemService(DownloadManager::class.java)
                val result = mutableMapOf<String, String>()
                downloads.forEach { (modelId, downloadId) ->
                    if (modelId !in visibleIds) return@forEach
                    val text = runCatching {
                        manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                            if (!cursor.moveToFirst()) return@use null
                            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                            val done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            when (status) {
                                DownloadManager.STATUS_FAILED -> getString(R.string.download_failed)
                                DownloadManager.STATUS_SUCCESSFUL -> getString(R.string.installing)
                                else -> progressText(done, total)
                            }
                        }
                    }.getOrNull()
                    if (text != null) result[modelId] = text
                }
                visibleIds.forEach { modelId ->
                    ModelDownloader.snapshot(modelId)?.takeIf { it.running }?.let {
                        result[modelId] = progressText(it.done, it.total)
                    }
                }
                result
            }
            if (generation == refreshGeneration) texts.forEach { (id, text) ->
                progressViews[id]?.let { view ->
                    if (view.text.toString() != text) view.text = text
                    view.visibility = View.VISIBLE
                }
            }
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
            running.mapNotNull { (modelId, id) ->
                val status = ModelInstaller.downloadStatus(this@VoiceAsrSettingsActivity, id)
                if (ModelInstaller.isRunning(status)) null else Triple(modelId, id, status)
            }
        }
        if (finished.isEmpty()) return false
        finished.filter { it.third == DownloadManager.STATUS_FAILED }.forEach {
            failedModels.add(it.first)
        }
        withContext(Dispatchers.IO) {
            finished.forEach { ModelInstaller.forgetDownload(this@VoiceAsrSettingsActivity, it.second) }
        }

        return true
    }

    /**
     * Unpacks archives that the download manager already finished. Runs here (and
     * not in a broadcast receiver) because extraction easily outlives the few
     * seconds a receiver is allowed to live.
     */
    private fun installPendingArchives() {
        lifecycleScope.launch {
            val archives = withContext(Dispatchers.IO) {
                val inFlight = ModelInstaller.pendingDownloads(this@VoiceAsrSettingsActivity).keys
                ModelInstaller.pendingArchives(this@VoiceAsrSettingsActivity)
                    .filterNot { archive -> inFlight.any { archive.name.startsWith(it) } }
            }
            archives.forEach { archive ->
                val modelId = ModelCatalog.all().firstOrNull { archive.name.startsWith(it.id) }?.id ?: archive.name
                if (!markInstalling(modelId, archive.name)) return@forEach
                refreshAll()
                val installed = try {
                    withContext(Dispatchers.IO) {
                        runCatching { ModelInstaller.installArchive(this@VoiceAsrSettingsActivity, archive) }.getOrNull()
                    }
                } finally {
                    clearInstalling(modelId, archive.name)
                }
                if (installed == null) failedModels.add(modelId) else failedModels.remove(modelId)
                toast(if (installed == null) getString(R.string.import_failed) else getString(R.string.import_succeeded, installed))
                refreshAll()
            }
        }
    }


    private fun confirmDelete(model: InstalledModel) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_confirm_message, modelLabel(model.id)))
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

    private fun modelLabel(id: String): String = VoiceModelPageCatalog.label(ModelCatalog.all(), id)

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
