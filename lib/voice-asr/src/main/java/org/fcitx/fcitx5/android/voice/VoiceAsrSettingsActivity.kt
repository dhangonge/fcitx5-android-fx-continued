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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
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

class VoiceAsrSettingsActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var contentScroll: ScrollView
    private var ticker: Job? = null
    private var progressJob: Job? = null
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
        DynamicColors.applyToActivityIfAvailable(this)
        enableEdgeToEdge()
        catalogKind = savedInstanceState?.getString("catalogKind")?.let { value ->
            ModelKind.entries.firstOrNull { it.name == value }
        }
        githubSources.addAll(savedInstanceState?.getStringArrayList("githubSources").orEmpty())
        failedModels.addAll(savedInstanceState?.getStringArrayList("failedModels").orEmpty())
        cancelledModels.addAll(savedInstanceState?.getStringArrayList("cancelledModels").orEmpty())
        restoredScroll = savedInstanceState?.getInt("modelScroll") ?: 0
        pendingDownload = savedInstanceState?.getString("pendingDownload")
            ?.let { id -> ModelCatalog.all().firstOrNull { it.id == id } }
        content = verticalLayout {
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        val toolbar = MaterialToolbar(this).apply {
            title = getString(R.string.voice_settings_title)
            setBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface))
        }
        val appBar = AppBarLayout(this).apply {
            elevation = 0f
            addView(toolbar, AppBarLayout.LayoutParams(matchParent, dp(64)))
        }
        contentScroll = content.wrapInScrollView().apply { isFillViewport = true }
        val root = verticalLayout {
            setBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface))
            add(appBar, lParams(matchParent, wrapContent))
            add(tabStrip(), lParams(matchParent, wrapContent) {
                startMargin = dp(20)
                marginEnd = dp(20)
                bottomMargin = dp(4)
            })
            add(contentScroll, lParams(matchParent, 0) { weight = 1f })
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            view.updateLayoutParams<ViewGroup.LayoutParams> { height = dp(64) + bars.top }
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(contentScroll) { _, insets ->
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

    private fun tabStrip(): View = horizontalLayout {
        add(materialButton {
            text = getString(R.string.voice_local_models)
            isSelected = true
            isEnabled = false
        }, lParams(0, wrapContent) { weight = 1f })
        add(materialButton {
            text = getString(R.string.voice_online_services)
            setOnClickListener {
                runCatching {
                    startActivity(
                        Intent().setClassName(
                            packageName,
                            "org.fcitx.fcitx5.android.ui.main.settings.behavior.VoiceCloudSettingsActivity"
                        )
                    )
                }.onFailure { toast(getString(R.string.voice_online_unavailable)) }
            }
        }, lParams(0, wrapContent) { weight = 1f; startMargin = dp(8) })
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
                    running = ModelCatalog.all()
                        .filter { ModelDownloader.isRunning(it.id) || isInstalling(it.id) }
                        .map { it.id }.toSet(),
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
        progressIndicators.clear()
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
        content.addBlock(materialButton {
            text = getString(R.string.import_model)
            setOnClickListener { runCatching { importModel.launch(arrayOf("*/*")) } }
        }, bottom = 4)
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
        val labels = arrayOf(
            getString(R.string.voice_filter_all),
            getString(R.string.streaming_section),
            getString(R.string.batch_section),
        )
        content.addBlock(materialButton {
            text = getString(R.string.voice_filter_label, labels[kinds.indexOf(catalogKind)])
            setOnClickListener {
                MaterialAlertDialogBuilder(this@VoiceAsrSettingsActivity)
                    .setTitle(R.string.voice_filter_title)
                    .setSingleChoiceItems(labels, kinds.indexOf(catalogKind)) { dialog, selected ->
                        catalogKind = kinds[selected]
                        dialog.dismiss()
                        render(state)
                    }.show()
            }
        }, bottom = 8)

        VoiceModelPageCatalog.downloadable(
            ModelCatalog.all(), state.installed.map { it.id }.toSet(), catalogKind
        ).forEach { remote ->
            val busy = remote.id in state.running ||
                state.downloads.containsKey(remote.id) ||
                state.unpacking.any { it.startsWith(remote.id) } ||
                isInstalling(remote.id)
            val column = verticalLayout {
                add(textView {
                    text = remote.label
                    textSize = 15f
                }, lParams(matchParent, wrapContent))
                if (remote.id in state.failures) {
                    addLabel(getString(R.string.voice_download_retry_hint), size = 13f, bottom = 4)
                }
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
                    progress.text = getString(R.string.installing)
                    progress.visibility = View.VISIBLE
                }
                if (busy && (state.downloads[remote.id] != null || ModelDownloader.isRunning(remote.id))) {
                    add(materialButton {
                        text = getString(R.string.cancel_download)
                        setOnClickListener { cancelDownload(remote) }
                    }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                }
                if (!busy) {
                    val source = textView { textSize = 13f }
                    fun updateSource() {
                        val github = !VoiceModelPageCatalog.usesMirror(remote, remote.id in githubSources)
                        source.text = getString(
                            R.string.voice_source_size,
                            getString(if (github) R.string.voice_source_github else R.string.voice_source_mirror),
                            formatSize(VoiceModelPageCatalog.downloadBytes(remote, remote.id in githubSources)),
                        )
                    }
                    updateSource()
                    add(source, lParams(matchParent, wrapContent) { topMargin = dp(4) })
                    if (remote.hasMirror) add(materialButton {
                        text = getString(R.string.voice_change_source)
                        contentDescription = "${getString(R.string.voice_change_source)}：${remote.label}"
                        setOnClickListener {
                            MaterialAlertDialogBuilder(this@VoiceAsrSettingsActivity)
                                .setTitle(R.string.voice_change_source)
                                .setSingleChoiceItems(
                                    arrayOf(
                                        getString(R.string.voice_source_size, getString(R.string.voice_source_mirror), formatSize(remote.mirrorBytes)),
                                        getString(R.string.voice_source_size, getString(R.string.voice_source_github), formatSize(remote.archiveBytes)),
                                    ),
                                    if (remote.id in githubSources) 1 else 0,
                                ) { dialog, selected ->
                                    if (selected == 1) githubSources.add(remote.id) else githubSources.remove(remote.id)
                                    updateSource()
                                    dialog.dismiss()
                                }.show()
                        }
                    }, lParams(wrapContent, wrapContent) { topMargin = dp(4) })
                    add(materialButton {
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
            content.addCard(column, bottom = 12)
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
            val column = verticalLayout {
                add(textView {
                    text = modelLabel(model.id)
                    textSize = 16f
                }, lParams(matchParent, wrapContent))
                add(horizontalLayout {
                    add(materialButton {
                        text = getString(if (activeId == model.id) R.string.in_use else R.string.use)
                        isEnabled = activeId != model.id
                        setOnClickListener { setActive(kind, model.id) }
                    }, lParams(0, wrapContent) { weight = 1f })
                    add(materialButton {
                        text = getString(R.string.voice_model_delete)
                        contentDescription = getString(R.string.voice_delete_model_label, modelLabel(model.id))
                        setOnClickListener { confirmDelete(model) }
                    }, lParams(0, wrapContent) { weight = 1f; startMargin = dp(8) })
                }, lParams(matchParent, wrapContent) { topMargin = dp(8) })
            }
            content.addCard(column, bottom = 8, selected = activeId == model.id)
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
            val result = withContext(Dispatchers.IO) {
                runCatching { ModelInstaller.enqueueDownload(this@VoiceAsrSettingsActivity, remote) }
            }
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
            data class ProgressSnapshot(val text: String?, val done: Long = 0, val total: Long = 0, val hasBar: Boolean = false, val installing: Boolean = false)
            val snapshots = withContext(Dispatchers.IO) {
                val manager = getSystemService(DownloadManager::class.java)
                val result = mutableMapOf<String, ProgressSnapshot>()
                downloads.forEach { (modelId, downloadId) ->
                    if (modelId !in visibleIds) return@forEach
                    val snap = runCatching {
                        manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                            if (!cursor.moveToFirst()) return@use null
                            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                            val done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            ProgressSnapshot(
                                text = when (status) {
                                    DownloadManager.STATUS_FAILED -> getString(R.string.download_failed)
                                    DownloadManager.STATUS_SUCCESSFUL -> getString(R.string.installing)
                                    else -> progressText(done, total)
                                },
                                done = done,
                                total = total,
                                hasBar = true,
                                installing = status == DownloadManager.STATUS_SUCCESSFUL,
                            )
                        }
                    }.getOrNull()
                    if (snap != null) result[modelId] = snap
                }
                visibleIds.forEach { modelId ->
                    ModelDownloader.snapshot(modelId)?.takeIf { it.running }?.let {
                        result[modelId] = ProgressSnapshot(progressText(it.done, it.total), it.done, it.total, hasBar = true)
                    }
                }
                result
            }
            if (generation == refreshGeneration) snapshots.forEach { (id, snap) ->
                progressViews[id]?.let { view ->
                    if (snap.text != null && view.text.toString() != snap.text) view.text = snap.text
                    if (snap.text != null) view.visibility = View.VISIBLE
                }
                if (snap.hasBar) updateIndicator(id, snap.done, snap.total, snap.installing)
            }
        }
    }

    private fun updateIndicator(modelId: String, done: Long, total: Long, installing: Boolean = false) {
        progressIndicators[modelId]?.apply {
            val indeterminate = installing || total <= 0
            if (isIndeterminate != indeterminate) {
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
        MaterialAlertDialogBuilder(this)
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
