/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.annotation.Keep
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.lifecycle.lifecycleScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContent
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.BooleanKey.ClipboardDbEmpty
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.BooleanKey.ClipboardListeningEnabled
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.State.AddMore
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.State.EnableListening
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.State.Normal
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.TransitionEvent.ClipboardDbUpdated
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.TransitionEvent.ClipboardListeningUpdated
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.utils.EventStateMachine
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.styledColorOrDefault
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

class ClipboardWindow(
    private val initialCategory: ClipboardCategory? = null
) : InputWindow.ExtendedInputWindow<ClipboardWindow>() {
    private val service: FcitxInputMethodService by manager.inputMethodService()
    private val windowManager: InputWindowManager by manager.must()
    private val theme by manager.theme()

    private val undo: ClipboardUndo by lazy { ClipboardUndo(ui.root, theme, service.lifecycleScope) }

    private lateinit var stateMachine: EventStateMachine<ClipboardStateMachine.State, ClipboardStateMachine.TransitionEvent, ClipboardStateMachine.BooleanKey>

    @Keep
    private val clipboardEnabledListener = ManagedPreference.OnChangeListener<Boolean> { _, it ->
        stateMachine.push(
            ClipboardListeningUpdated, ClipboardListeningEnabled to it
        )
    }

    private val prefs = AppPrefs.getInstance().clipboard
    private var lastCategory by AppPrefs.getInstance().internal.lastClipboardCategory

    private val clipboardEnabledPref = prefs.clipboardListening
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste
    private val clipboardMaskSensitive by prefs.clipboardMaskSensitive

    private val clipboardEntryRadius by ThemeManager.prefs.clipboardEntryRadius

    private var currentCategory = initialCategory ?: ClipboardCategory.All
    private var tabsJob: Job? = null
    private var adapterSubmitJob: Job? = null
    private val pasteJob by lazy { ClipboardPasteJob(service.lifecycleScope) }

    private val adapter: ClipboardAdapter by lazy {
        object : ClipboardAdapter(
            theme,
            context.dp(clipboardEntryRadius.toFloat()),
            clipboardMaskSensitive,
            service::acceptsClipboardMedia
        ) {
            override fun onPin(id: Int) {
                service.lifecycleScope.launch { ClipboardManager.pin(id) }
            }

            override fun onUnpin(id: Int) {
                service.lifecycleScope.launch { ClipboardManager.unpin(id) }
            }

            override fun onEdit(id: Int) {
                AppUtil.launchClipboardEdit(context, id)
            }

            override fun onOpenFile(entry: ClipboardEntry) {
                val uri = runCatching { Uri.parse(entry.text) }.getOrNull() ?: return
                val mimeType = runCatching { context.contentResolver.getType(uri) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: entry.type.takeIf {
                        it.isNotBlank() && it != ClipDescription.MIMETYPE_TEXT_URILIST
                    }
                    ?: "*/*"
                val target = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeType)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(target, null).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    service.startActivity(chooser)
                }.onFailure {
                    Toast.makeText(
                        context,
                        it.message ?: context.getString(R.string.unknown_error),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            override fun onCopyImage(entry: ClipboardEntry) {
                pasteJob.start { service.exportClipboardImage(entry, share = false) }
            }

            override fun onShare(entry: ClipboardEntry) {
                if (entry.isImage()) {
                    pasteJob.start { service.exportClipboardImage(entry, share = true) }
                    return
                }
                val target = if (entry.isUriEntry()) {
                    val uri = Uri.parse(entry.text)
                    val mimeType = runCatching { context.contentResolver.getType(uri) }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: entry.type.takeIf {
                            it.isNotBlank() && it != ClipDescription.MIMETYPE_TEXT_URILIST
                        }
                        ?: "*/*"
                    Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        clipData = ClipData.newUri(context.contentResolver, "clipboard", uri)
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, entry.text)
                    }
                }
                val chooser = Intent.createChooser(target, null).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                service.startActivity(chooser)
            }

            override fun shouldShowUpload(entry: ClipboardEntry): Boolean {
                return entry.text.isNotBlank() &&
                    currentCategory in setOf(ClipboardCategory.Favorites, ClipboardCategory.Local)
            }

            override fun onUpload(entry: ClipboardEntry) {
                val item = ClipboardContent(entry.text, entry.isUriEntry())
                if (!MainService.submitCapturedClipboard(context, item, "manual-upload")) {
                    Toast.makeText(context, R.string.please_set_server_address, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onSplitText(text: String) {
                windowManager.attachWindow(TokenizedClipboardWindow(text))
            }

            override fun onSearch(query: String) {
                val webSearchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra(SearchManager.QUERY, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    service.startActivity(webSearchIntent)
                }
            }

            override fun onDial(number: String) {
                val intent = Intent(Intent.ACTION_DIAL).apply {
                    data = Uri.fromParts("tel", number, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    service.startActivity(intent)
                }
            }

            override fun onOpenLink(uri: android.net.Uri) {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    service.startActivity(intent)
                }
            }

            override fun onViewImage(uri: Uri) {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching {
                    service.startActivity(intent)
                }
            }

            override fun onDelete(id: Int) {
                service.lifecycleScope.launch {
                    undo.show(ClipboardManager.deleteAll(listOf(id)))
                }
            }

            override fun onPaste(entry: ClipboardEntry) {
                pasteJob.start {
                    if (service.commitClipboardEntry(entry) && clipboardReturnAfterPaste &&
                        windowManager.isAttached(this@ClipboardWindow)
                    ) {
                        windowManager.attachWindow(KeyboardWindow)
                    }
                }
            }
        }
    }

    private fun entriesPager(category: ClipboardCategory) = Pager(
        PagingConfig(
            pageSize = 16,
            enablePlaceholders = false
        )
    ) {
        when (category) {
            ClipboardCategory.All -> ClipboardManager.allEntries()
            ClipboardCategory.Favorites -> ClipboardManager.favoriteEntries()
            ClipboardCategory.Local -> ClipboardManager.localTextEntries()
            ClipboardCategory.Media -> ClipboardManager.mediaEntries()
            ClipboardCategory.Remote -> ClipboardManager.remoteEntries()
            is ClipboardCategory.Custom -> ClipboardManager.groupEntries(category.id)
        }
    }

    private fun submitCategory(category: ClipboardCategory) {
        ui.setSelectedCategory(category)
        if (currentCategory == category && adapterSubmitJob?.isActive == true) return
        currentCategory = category
        lastCategory = category.name
        adapterSubmitJob?.cancel()
        adapterSubmitJob = service.lifecycleScope.launch {
            entriesPager(category).flow.collectLatest {
                adapter.submitData(it)
            }
        }
    }

    private val ui: ClipboardUi by lazy {
        ClipboardUi(context, theme).apply {
            recyclerView.apply {
                layoutManager = StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL)
                itemAnimator = null
                adapter = this@ClipboardWindow.adapter
            }
            setSelectedCategory(currentCategory)
            setOnCategorySelectedListener(::submitCategory)
            ItemTouchHelper(object : ItemTouchHelper.Callback() {
                override fun getMovementFlags(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder
                ): Int {
                    return makeMovementFlags(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT)
                }

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    return false
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                    val entry = adapter.getEntryAt(viewHolder.bindingAdapterPosition) ?: return
                    adapter.onDelete(entry.id)
                }
            }).attachToRecyclerView(recyclerView)
            enableUi.enableButton.setOnClickListener {
                clipboardEnabledPref.setValue(true)
            }
            deleteAllButton.setOnClickListener {
                val category = currentCategory
                service.lifecycleScope.launch {
                    val skipPinned = ClipboardManager.haveUnpinned(category)
                    if (category == currentCategory && deleteAllButton.isShown) {
                        promptDeleteAll(category, skipPinned)
                    }
                }
            }
            searchButton.setOnClickListener {
                val category = currentCategory
                val draft = if (category is ClipboardCategory.Custom) {
                    ClipboardSearchDraft(ClipboardSearchInputState(), category, true, false, null)
                } else null
                service.inputView?.openClipboardSearch(draft)
            }
            settingsButton.setOnClickListener {
                AppUtil.launchMainToRoute(context, SettingsRoute.Clipboard)
            }
        }
    }

    override fun onCreateView(): View {
        if (initialCategory == null) {
            currentCategory = ClipboardCategory.fromPreference(lastCategory)
        }
        return ui.root
    }

    private var promptMenu: PopupMenu? = null

    private fun promptDeleteAll(category: ClipboardCategory, skipPinned: Boolean) {
        promptMenu?.dismiss()
        promptMenu = PopupMenu(context, ui.deleteAllButton).apply {
            menu.add(buildSpannedString {
                bold {
                    color(context.styledColorOrDefault(android.R.attr.colorAccent, theme.genericActiveForegroundColor)) {
                        append(context.getString(if (skipPinned) R.string.delete_all_except_pinned else R.string.delete_all_pinned_items))
                    }
                }
            }).isEnabled = false
            menu.add(R.string.clipboard_keep_filed).isEnabled = false
            menu.add(android.R.string.cancel)
            menu.item(android.R.string.ok) {
                service.lifecycleScope.launch {
                    undo.show(ClipboardManager.deleteAll(category, skipPinned))
                }
            }
            setOnDismissListener {
                if (it === promptMenu) promptMenu = null
            }
            show()
        }
    }

    override fun onAttached() {
        val isEmpty = ClipboardManager.itemCount == 0
        val isListening = clipboardEnabledPref.getValue()
        val initialState = when {
            !isListening -> EnableListening
            isEmpty -> AddMore
            else -> Normal
        }
        stateMachine = ClipboardStateMachine.new(initialState, isEmpty, isListening) {
            ui.switchUiByState(it)
        }
        // manually switch to initial ui
        ui.switchUiByState(initialState)
        adapter.addLoadStateListener {
            val empty = it.append.endOfPaginationReached && adapter.itemCount < 1
            stateMachine.push(ClipboardDbUpdated, ClipboardDbEmpty to empty)
        }
        tabsJob = service.lifecycleScope.launch {
            ClipboardManager.tabs().collectLatest { tabs ->
                ui.categories.bind(tabs)
                submitCategory(tabs.fallback(currentCategory))
            }
        }
        clipboardEnabledPref.registerOnChangeListener(clipboardEnabledListener)
    }

    override fun onDetached() {
        pasteJob.cancel()
        clipboardEnabledPref.unregisterOnChangeListener(clipboardEnabledListener)
        tabsJob?.cancel()
        adapter.onDetached()
        adapterSubmitJob?.cancel()
        promptMenu?.dismiss()
        undo.close()
    }

    override val title: String by lazy {
        context.getString(R.string.clipboard)
    }

    override fun onCreateBarExtension(): View = ui.extension
}
