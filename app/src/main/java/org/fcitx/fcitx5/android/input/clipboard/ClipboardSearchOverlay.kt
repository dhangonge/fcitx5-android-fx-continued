/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 * Ported from the swan (天鹅) fork: https://github.com/boomker/fcitx5-android
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.recyclerview.widget.LinearLayoutManager
import org.fcitx.fcitx5.android.data.phrases.PhraseBook
import org.fcitx.fcitx5.android.data.phrases.PhraseStore
import org.fcitx.fcitx5.android.input.phrases.PhraseAdapter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.ClipboardSearchDismissReason
import org.fcitx.fcitx5.android.data.clipboard.shouldDismissClipboardSearch
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.theme.Theme

// A phone in landscape often has room for the header alone above the keyboard.
internal fun clipboardSearchPaneWidth(width: Int, height: Int, density: Float): Int {
    if (width <= height || height >= 520 * density || width < 560 * density) return 0
    // Leave a 360 dp keyboard where possible, then share the space up to a
    // phone-width panel so the batch actions can fit without scrolling.
    val available = minOf(width / 2, width - (360 * density).toInt())
    return available.coerceIn((240 * density).toInt(), (384 * density).toInt())
}

internal class ClipboardSearchDraft(
    val input: ClipboardSearchInputState,
    val category: ClipboardCategory,
    val explicitCategory: Boolean,
    val pinned: Boolean,
    val selectedIds: List<Int>?,
    val phrases: Boolean = false,
    val groupId: String? = null
) {
    companion object {
        fun phrases(group: String?) = ClipboardSearchDraft(
            ClipboardSearchInputState(), ClipboardCategory.All, true, false, null, true, group
        )
    }
}

class ClipboardSearchOverlay(
    private val context: Context,
    private val theme: Theme,
    entryRadius: Float,
    maskSensitive: Boolean,
    private val scope: CoroutineScope,
    private val onClose: () -> Unit,
    private val onCursorPositioned: () -> Unit,
    private val onPhraseClick: (String) -> Boolean,
    private val onEntryClick: suspend (ClipboardEntry, Boolean) -> Boolean
) {
    private val ui = ClipboardSearchUi(context, theme)
    val root get() = ui.root
    private val inputState = ClipboardSearchInputState()

    private val pasteJob = ClipboardPasteJob(scope)
    private val adapter = ClipboardSearchAdapter(theme, entryRadius, maskSensitive) { entry ->
        pasteJob.start {
            if (onEntryClick(entry, isPinned)) {
                requestDismiss(ClipboardSearchDismissReason.ResultClick)
            }
        }
    }
    private var searchingPhrases = false
    private var phraseGroup: String? = null
    private var phraseBook: PhraseBook? = null
    private val phraseAdapter by lazy {
        PhraseAdapter(theme, paste = {
            if (searchingPhrases && onPhraseClick(it.body)) requestDismiss(ClipboardSearchDismissReason.ResultClick)
        })
    }
    private var searchJob: Job? = null
    private var tabsJob: Job? = null
    private var selectedCategory: ClipboardCategory = ClipboardCategory.Local
    private var categoryExplicitlySelected = false
    private val undo = ClipboardUndo(root, theme, scope) { onInputChanged(force = true) }
    private var session = 0
    private var lastSearch: Search? = null

    private data class Search(val query: String, val category: ClipboardCategory, val fallback: Boolean)

    var isPinned = false
        private set

    val selectionMode: Boolean
        get() = adapter.selectionMode

    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var dragActivated = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var initialTranslationX = 0f
    private var initialTranslationY = 0f
    private val activateDrag = Runnable {
        dragActivated = true
        InputFeedbacks.hapticFeedback(ui.dragHandle, longPress = true)
    }

    init {
        ui.recyclerView.layoutManager =
            StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL)
        ui.recyclerView.itemAnimator = null
        ui.recyclerView.adapter = adapter
        ui.backButton.setOnClickListener {
            requestDismiss(ClipboardSearchDismissReason.Explicit)
        }
        ui.pinButton.setOnClickListener {
            isPinned = !isPinned
            ui.setPinned(isPinned)
        }
        ui.clearButton.setOnClickListener {
            inputState.clear()
            onCursorPositioned()
            onInputChanged()
        }
        ui.selectButton.setOnClickListener {
            setSelectionMode(!adapter.selectionMode)
        }
        ui.selectAllButton.setOnClickListener { adapter.selectAll() }
        ui.invertSelectionButton.setOnClickListener { adapter.invertSelection() }
        ui.fileButton.setOnClickListener {
            val ids = adapter.selectedEntryIds()
            if (ids.isNotEmpty()) {
                org.fcitx.fcitx5.android.ui.main.ClipboardCategoryActivity.open(context, ids)
                requestDismiss(ClipboardSearchDismissReason.Explicit)
            }
        }
        ui.batchDeleteButton.setOnClickListener { batchDelete() }
        ui.batchPinButton.setOnClickListener { batchSetPinned(true) }
        ui.batchUnpinButton.setOnClickListener { batchSetPinned(false) }
        adapter.onSelectionChanged = { count -> ui.setSelectionCount(count) }
        ui.setOnCategorySelectedListener { category ->
            selectedCategory = category
            categoryExplicitlySelected = true
            ui.setSelectedCategory(category)
            onInputChanged()
        }
        ui.setOnCursorPositionedListener(::setCursor)
        ui.setOnSelectionListener(::selectWordAt, ::moveSelectionEdge)
        setupDragging()
        ui.setSelectedCategory(selectedCategory)
        ui.setPinned(isPinned)
        showInitialState()
    }

    internal fun draft() = ClipboardSearchDraft(
        ClipboardSearchInputState().apply { restoreFrom(inputState) },
        selectedCategory, categoryExplicitlySelected, isPinned,
        if (selectionMode) adapter.selectedEntryIds() else null, searchingPhrases, phraseGroup
    )

    internal fun open(draft: ClipboardSearchDraft?) {
        if (draft == null) inputState.clear() else inputState.restoreFrom(draft.input)
        selectedCategory = draft?.category ?: ClipboardCategory.Local
        categoryExplicitlySelected = draft?.explicitCategory ?: false
        isPinned = draft?.pinned ?: false
        ui.panel.translationX = 0f
        ui.panel.translationY = 0f
        adapter.submitList(emptyList())
        setSelectionMode(false)
        searchingPhrases = draft?.phrases == true
        phraseGroup = draft?.groupId
        ui.setPhraseMode(searchingPhrases)
        tabsJob?.cancel()
        if (!searchingPhrases) {
            tabsJob = scope.launch {
                ClipboardManager.tabs().collect { tabs ->
                    ui.categories.bind(tabs)
                    val valid = tabs.fallback(selectedCategory)
                    ui.setSelectedCategory(valid)
                    if (valid != selectedCategory) {
                        selectedCategory = valid
                        onInputChanged(force = true)
                    }
                }
            }
        }
        if (searchingPhrases) {
            ui.recyclerView.layoutManager = LinearLayoutManager(context)
            ui.recyclerView.adapter = phraseAdapter
        } else if (ui.recyclerView.adapter !== adapter) {
            ui.recyclerView.layoutManager = StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL)
            ui.recyclerView.adapter = adapter
        }
        ui.setSelectedCategory(selectedCategory)
        ui.setPinned(isPinned)
        setSelectionMode(draft?.selectedIds != null)
        onInputChanged(force = true, selectedIds = draft?.selectedIds)
    }

    fun close() {
        pasteJob.cancel()
        ui.dragHandle.removeCallbacks(activateDrag)
        dragActivated = false
        session++
        tabsJob?.cancel()
        searchJob?.cancel()
        searchJob = null
        lastSearch = null
        if (searchingPhrases) phraseAdapter.submit(emptyList())
        searchingPhrases = false
        phraseGroup = null
        phraseBook = null
        adapter.setSelectionMode(false)
        ui.setSelectionMode(false)
        adapter.submitList(null)
        inputState.clear()
        ui.clearInput()
        undo.close()
    }

    fun setSelectionMode(enabled: Boolean) {
        if (adapter.selectionMode == enabled) return
        adapter.setSelectionMode(enabled)
        ui.setSelectionMode(enabled)
        ui.setSelectionCount(0)
        if (!enabled) {
            ui.renderInput(inputState)
        } else if (inputState.preeditText.isNotEmpty()) {
            inputState.setPreedit(FormattedText.Empty)
            onCursorPositioned()
            onInputChanged()
        }
    }

    fun requestDismiss(reason: ClipboardSearchDismissReason): Boolean {
        if (!shouldDismissClipboardSearch(isPinned, reason)) return false
        onClose()
        return true
    }

    internal val inputRouter = ClipboardSearchInputRouter(
        state = inputState,
        selecting = { adapter.selectionMode },
        onInputChanged = ::onInputChanged,
        onCursorMoved = { ui.renderInput(inputState) },
        resetEngine = onCursorPositioned
    )

    private fun setCursor(offset: Int) {
        val inputChanged = inputState.setCursor(offset)
        onCursorPositioned()
        if (inputChanged) onInputChanged() else ui.renderInput(inputState)
    }

    private fun selectWordAt(offset: Int) {
        val hadPreedit = inputState.preeditText.isNotEmpty()
        onCursorPositioned()
        val selected = inputState.selectWordAt(offset)
        if (hadPreedit) onInputChanged() else if (selected) ui.renderInput(inputState)
    }

    private fun moveSelectionEdge(offset: Int, isStart: Boolean) {
        if (inputState.moveSelectionEdge(offset, isStart)) {
            ui.renderInput(inputState)
        } else {
            ui.refreshCaret()
        }
    }

    private fun onInputChanged() = onInputChanged(force = false)

    private fun onInputChanged(force: Boolean, selectedIds: List<Int>? = null) {
        ui.renderInput(inputState)
        val query = inputState.text.trim()
        val search = Search(query, selectedCategory, !categoryExplicitlySelected)
        if (!force && search == lastSearch) return
        lastSearch = search
        searchJob?.cancel()
        adapter.clearSelection()
        adapter.submitList(null)
        if (searchingPhrases) {
            ui.showMessage(context.getString(R.string.clipboard_search_searching))
            searchJob = scope.launch {
                try {
                    if (!force && query.isNotEmpty()) delay(90)
                    val book = phraseBook ?: PhraseStore.local.read().also { phraseBook = it }
                    val group = phraseGroup
                    val results = withContext(Dispatchers.Default) { book.filter(group, query) }
                    if (results.isEmpty()) ui.showMessage(context.getString(R.string.phrase_no_result))
                    else ui.showResults(context.getString(R.string.phrase_search_count, results.size))
                    phraseAdapter.submit(results)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ui.showMessage(context.getString(R.string.phrase_error))
                }
            }
            return
        }
        if (query.isEmpty() && !categoryExplicitlySelected) {
            showInitialState()
            return
        }
        ui.showMessage(ui.ctx.getString(R.string.clipboard_search_searching))
        searchJob = scope.launch(Dispatchers.Main.immediate) {
            if (!force && query.isNotEmpty()) delay(120)
            val result = try {
                withContext(Dispatchers.IO) {
                    ClipboardManager.search(
                        query = query,
                        category = search.category,
                        fallbackFromLocalToAll = search.fallback
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (search == lastSearch) {
                    lastSearch = null
                    ui.showMessage(ui.ctx.getString(R.string.unknown_error))
                }
                return@launch
            }
            if (search != lastSearch) return@launch
            if (selectedIds != null && selectionMode) {
                adapter.restoreSelection(selectedIds, result.entries)
            }
            adapter.submitList(result.entries)
            if (result.entries.isEmpty()) {
                ui.showMessage(ui.ctx.getString(R.string.clipboard_search_no_results))
            } else {
                val status = if (result.usedAutomaticFallback) {
                    R.string.clipboard_search_auto_all_results
                } else when (result.category) {
                    is ClipboardCategory.Custom -> R.string.clipboard_group_results
                    ClipboardCategory.All -> R.string.clipboard_search_all_results
                    ClipboardCategory.Favorites -> R.string.clipboard_search_favorite_results
                    ClipboardCategory.Local -> R.string.clipboard_search_local_results
                    ClipboardCategory.Remote -> R.string.clipboard_search_remote_results
                    ClipboardCategory.Media -> R.string.clipboard_search_media_results
                }
                ui.showResults(ui.ctx.getString(status, result.entries.size))
            }
        }
    }

    private fun showInitialState() {
        ui.showMessage(ui.ctx.getString(R.string.clipboard_search_initial))
    }

    private fun batchDelete() {
        val ids = adapter.selectedEntryIds()
        if (ids.isEmpty()) return
        val currentSession = session
        setSelectionMode(false)
        scope.launch {
            val deleted = ClipboardManager.deleteAll(ids)
            if (currentSession == session) {
                undo.show(deleted)
                onInputChanged(force = true)
            } else {
                undo.commitDetached(deleted)
            }
        }
    }

    private fun batchSetPinned(pinned: Boolean) {
        val ids = adapter.selectedEntryIds()
        if (ids.isEmpty()) return
        val currentSession = session
        setSelectionMode(false)
        scope.launch {
            ClipboardManager.setPinned(ids, pinned)
            if (currentSession != session) return@launch
            onInputChanged(force = true)
            val message = if (pinned) R.string.clipboard_search_batch_pinned
                else R.string.clipboard_search_batch_unpinned
            Toast.makeText(context, context.getString(message, ids.size), Toast.LENGTH_SHORT)
                .also { it.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, 0) }.show()
        }
    }

    private fun setupDragging() {
        ui.dragHandle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    initialTranslationX = ui.panel.translationX
                    initialTranslationY = ui.panel.translationY
                    dragActivated = false
                    view.postDelayed(activateDrag, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragActivated && dx * dx + dy * dy > touchSlop * touchSlop) {
                        view.removeCallbacks(activateDrag)
                    }
                    if (dragActivated) {
                        val minX = -ui.panel.left.toFloat()
                        val maxX = (root.width - ui.panel.right).toFloat()
                        val minY = -ui.panel.top.toFloat()
                        val maxY = (root.height - ui.panel.bottom).toFloat()
                        ui.panel.translationX = (initialTranslationX + dx).coerceIn(minX, maxX)
                        ui.panel.translationY = (initialTranslationY + dy).coerceIn(minY, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(activateDrag)
                    val handled = dragActivated
                    dragActivated = false
                    if (!handled && event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                    true
                }
                else -> false
            }
        }
    }
}
