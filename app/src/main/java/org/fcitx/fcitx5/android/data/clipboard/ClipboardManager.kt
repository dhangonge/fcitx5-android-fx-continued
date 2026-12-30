/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.annotation.Keep
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDao
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardGroup
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardMembership
import org.fcitx.fcitx5.android.data.clipboard.db.HiddenClipboardCategory
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.fcitx.fcitx5.android.utils.WeakHashSet
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.clipboardManager
import org.fcitx.fcitx5.android.utils.resolveClipboardUriFileName
import timber.log.Timber

object ClipboardManager : ClipboardManager.OnPrimaryClipChangedListener,
    CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    // Older SQLite builds support at most 999 bind variables per statement.
    private const val ID_BATCH_SIZE = 900
    private lateinit var clbDb: ClipboardDatabase
    private lateinit var clbDao: ClipboardDao

    fun interface OnClipboardUpdateListener {
        fun onUpdate(entry: ClipboardEntry)
    }

    private val clipboardManager = appContext.clipboardManager

    private val mutex = Mutex()

    var itemCount: Int = 0
        private set

    private suspend fun updateItemCount() {
        itemCount = clbDao.itemCount()
    }

    private val onUpdateListeners = WeakHashSet<OnClipboardUpdateListener>()

    @Volatile
    var transformer: ((String) -> String)? = null

    fun addOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.add(listener)
    }

    fun removeOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.remove(listener)
    }

    private val enabledPref = AppPrefs.getInstance().clipboard.clipboardListening
    private val keepOrder by AppPrefs.getInstance().clipboard.clipboardKeepOrder

    @Keep
    private val enabledListener = ManagedPreference.OnChangeListener<Boolean> { _, value ->
        if (value) {
            clipboardManager.addPrimaryClipChangedListener(this)
        } else {
            clipboardManager.removePrimaryClipChangedListener(this)
        }
    }

    private val localLimitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimitLocal
    private val remoteLimitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimitRemote
    private val mediaLimitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimitMedia

    @Keep
    private val limitListener = ManagedPreference.OnChangeListener<Int> { _, _ ->
        launch {
            mutex.withLock {
                val trimmedMedia = clbDb.withTransaction { removeOutdated() }
                if (trimmedMedia) pruneMediaCache()
                updateItemCount()
            }
        }
    }

    var lastEntry: ClipboardEntry? = null

    private fun updateLastEntry(entry: ClipboardEntry) {
        lastEntry = entry
        onUpdateListeners.forEach { it.onUpdate(entry) }
    }

    private fun clearLastEntry() {
        lastEntry = null
        onUpdateListeners.forEach {
            it.onUpdate(
                ClipboardEntry(
                    text = "",
                    timestamp = System.currentTimeMillis()
                )
            )
        }
    }

    private suspend fun normalizeEntry(entry: ClipboardEntry): ClipboardEntry {
        if (!entry.isUriEntry()) return entry
        val staged = withContext(Dispatchers.IO) {
            ClipboardUriStore.stageForCommit(appContext, entry.text)
        } ?: return entry
        val type = staged.mimeType.takeUnless { it == "application/octet-stream" }
            ?: entry.type
        return entry.copy(text = staged.uri.toString(), type = type)
    }

    private suspend fun pruneMediaCache(latest: ClipboardEntry? = lastEntry) {
        try {
            val active = clbDao.retainedContentUris() + listOfNotNull(latest?.text)
            withContext(Dispatchers.IO) {
                ClipboardUriStore.prune(appContext, active)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w("Unable to prune clipboard cache: %s", e.javaClass.simpleName)
        }
    }

    private suspend fun insertOrUpdateEntry(
        entry: ClipboardEntry,
        notifyListeners: Boolean
    ): ClipboardEntry {
        val normalizedEntry = normalizeEntry(entry)
        if (normalizedEntry.text.isBlank()) return normalizedEntry
        return try {
            clbDao.find(
                normalizedEntry.text, normalizedEntry.sensitive, normalizedEntry.source, normalizedEntry.attachment,
                if (normalizedEntry.attachment) ClipboardUriStore.retainedAlias(appContext, normalizedEntry.text) else null
            )?.let {
                val updated = it.copy(
                    timestamp = normalizedEntry.timestamp,
                    originalText = normalizedEntry.originalText,
                    originalRootUri = normalizedEntry.originalRootUri,
                    type = normalizedEntry.type
                )
                if (notifyListeners) {
                    updateLastEntry(updated)
                }
                // The suggestion above still gets the new copy time, even with fixed history order.
                markUsed(it.id, normalizedEntry.timestamp)
                updated
            } ?: run {
                val (insertedEntry, trimmedMedia) = clbDb.withTransaction {
                    val rowId = clbDao.insert(normalizedEntry)
                    val trimmed = removeOutdated()
                    // new entry can be deleted immediately if clipboard limit == 0
                    (clbDao.get(rowId) ?: normalizedEntry) to trimmed
                }
                if (notifyListeners) {
                    updateLastEntry(insertedEntry)
                }
                updateItemCount()
                // The next copy after unfiling an image can be plain text.
                if (insertedEntry.isUriEntry()) pruneMediaCache(insertedEntry)
                else if (trimmedMedia) pruneMediaCache()
                insertedEntry
            }
        } catch (e: CancellationException) {
            throw e
        } catch (exception: Exception) {
            Timber.w("Failed to update clipboard database: %s", exception.javaClass.simpleName)
            if (notifyListeners) {
                updateLastEntry(normalizedEntry)
            }
            normalizedEntry
        }
    }

    fun init(context: Context) {
        clbDb = Room
            .databaseBuilder(context, ClipboardDatabase::class.java, "clbdb")
            .build()
        clbDao = clbDb.clipboardDao()
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(localLimitPref.key, localLimitPref.getValue())
        localLimitPref.registerOnChangeListener(limitListener)
        remoteLimitPref.registerOnChangeListener(limitListener)
        mediaLimitPref.registerOnChangeListener(limitListener)
    }

    suspend fun get(id: Int) = clbDao.get(id)

    internal fun tabs() = combine(clbDao.observeGroups(), clbDao.observeHidden(), ::ClipboardTabs)
        .distinctUntilChanged()

    internal suspend fun setCategoryVisible(category: ClipboardCategory, visible: Boolean) = mutex.withLock {
        require(category in ClipboardCategory.entries)
        if (visible) {
            clbDao.show(category.name)
        } else {
            val hidden = clbDao.hidden()
            require(ClipboardCategory.entries.any { it != category && it.name !in hidden })
            clbDao.hide(HiddenClipboardCategory(category.name))
        }
    }

    internal suspend fun saveGroup(id: Long?, name: String): Long = mutex.withLock {
        val trimmed = name.trim()
        val groups = clbDao.groups()
        require(trimmed.isNotEmpty() && groups.none { it.id != id && it.name.equals(trimmed, true) })
        if (id == null) {
            clbDao.createGroup(ClipboardGroup(name = trimmed, position = (groups.lastOrNull()?.position ?: -1) + 1))
        } else {
            check(clbDao.renameGroup(id, trimmed) == 1)
            id
        }
    }

    internal suspend fun removeGroup(groupId: Long) = mutex.withLock { clbDao.removeGroup(groupId) }

    internal suspend fun reorderGroups(ids: List<Long>) = mutex.withLock {
        clbDb.withTransaction {
            val current = clbDao.groups()
            require(ids.size == current.size && ids.toSet() == current.map { it.id }.toSet())
            ids.forEachIndexed { index, id -> clbDao.moveGroup(id, index) }
        }
    }

    internal suspend fun groupsForEntry(entryId: Int) = clbDao.groupsForEntry(entryId)

    internal suspend fun setMembership(
        ids: Collection<Int>, add: Set<Long>, remove: Set<Long>
    ) = mutex.withLock {
        require(add.intersect(remove).isEmpty())
        val batches = ids.distinct().chunked(ID_BATCH_SIZE)
        if (batches.isEmpty() || (add.isEmpty() && remove.isEmpty())) return@withLock
        val retained = mutableMapOf<Int, String>()
        try {
            if (add.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    for (batch in batches) {
                        for (entry in clbDao.selectedAttachments(batch)) {
                            retained[entry.id] = ClipboardUriStore.retain(appContext, entry.text)
                        }
                    }
                }
            }
            clbDb.withTransaction {
                retained.forEach { (id, uri) -> clbDao.retainAttachment(id, uri) }
                for (batch in batches) {
                    val active = clbDao.activeIds(batch)
                    check(active.size == batch.size)
                    for (group in add) clbDao.addToGroup(active.map { ClipboardMembership(group, it) })
                    for (group in remove) clbDao.removeFromGroup(group, active)
                }
            }
            lastEntry?.let { entry -> retained[entry.id]?.let { lastEntry = entry.copy(text = it) } }
        } catch (e: Exception) {
            if (retained.isNotEmpty()) pruneMediaCache()
            throw e
        }
    }

    internal fun groupEntries(groupId: Long) = clbDao.groupEntries(groupId)

    suspend fun haveUnpinned(category: ClipboardCategory) = when (category) {
        ClipboardCategory.All -> clbDao.haveUnpinnedEntries()
        ClipboardCategory.Favorites, is ClipboardCategory.Custom -> false
        ClipboardCategory.Local -> clbDao.haveUnpinnedTextEntriesBySource(ClipboardEntry.SOURCE_LOCAL)
        ClipboardCategory.Remote -> clbDao.haveUnpinnedEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
        ClipboardCategory.Media -> clbDao.haveUnpinnedMediaEntries()
    }

    fun allEntries() = clbDao.allEntries()

    fun favoriteEntries() = clbDao.favoriteEntries()

    fun localTextEntries() = clbDao.textEntriesBySource(ClipboardEntry.SOURCE_LOCAL)

    fun remoteTextEntries() = clbDao.textEntriesBySource(ClipboardEntry.SOURCE_REMOTE)

    fun remoteEntries() = clbDao.entriesBySource(ClipboardEntry.SOURCE_REMOTE)

    fun mediaEntries() = clbDao.mediaEntries()

    suspend fun pin(id: Int) = setPinned(listOf(id), true)

    suspend fun unpin(id: Int) = setPinned(listOf(id), false)

    suspend fun setPinned(ids: Collection<Int>, pinned: Boolean) {
        if (ids.isEmpty()) return
        mutex.withLock {
            clbDb.withTransaction {
                ids.chunked(ID_BATCH_SIZE).forEach { clbDao.updatePinStatusForIds(it, pinned) }
                !pinned && removeOutdated()
            }.also { if (it) pruneMediaCache() }
            if (!pinned) updateItemCount()
        }
    }

    suspend fun search(
        query: String,
        category: ClipboardCategory = ClipboardCategory.Local,
        fallbackFromLocalToAll: Boolean = true
    ): ClipboardSearchResult = searchClipboardEntries(
        query = query,
        category = category,
        fallbackFromLocalToAll = fallbackFromLocalToAll,
        searchCategory = search@{ target, normalizedQuery ->
            val text = when (target) {
                is ClipboardCategory.Custom -> {
                    val (media, entries) = clbDao.searchGroup(target.id, normalizedQuery).partition { it.attachment }
                    return@search mergeClipboardSearchEntries(
                        entries, searchMediaEntries(media, normalizedQuery, target, ::resolveMediaFileName)
                    )
                }
                ClipboardCategory.All -> clbDao.searchTextEntries(normalizedQuery)
                ClipboardCategory.Favorites -> clbDao.searchFavoriteTextEntries(normalizedQuery)
                ClipboardCategory.Local -> clbDao.searchTextEntriesBySource(
                    ClipboardEntry.SOURCE_LOCAL, normalizedQuery
                )
                ClipboardCategory.Remote -> clbDao.searchAllTextBySource(
                    ClipboardEntry.SOURCE_REMOTE, normalizedQuery
                )
                ClipboardCategory.Media -> emptyList()
            }
            if (target == ClipboardCategory.Local) {
                text
            } else {
                val media = searchMediaEntries(
                    clbDao.getAllMediaEntries(), normalizedQuery, target, ::resolveMediaFileName
                )
                mergeClipboardSearchEntries(text, media)
            }
        }
    )

    private fun resolveMediaFileName(entry: ClipboardEntry): String? =
        runCatching { Uri.parse(entry.text) }.getOrNull()
            ?.let { resolveClipboardUriFileName(appContext, it) }

    suspend fun markUsed(id: Int, timestamp: Long = System.currentTimeMillis()) {
        if (!keepOrder) clbDao.updateTime(id, timestamp)
    }

    suspend fun updateText(id: Int, text: String) {
        lastEntry?.let {
            if (id == it.id && !it.attachment) updateLastEntry(it.copy(text = text))
        }
        clbDao.updateText(id, text)
    }

    suspend fun deleteAll(ids: Collection<Int>) = markDeleted {
        ids.distinct().chunked(ID_BATCH_SIZE).flatMap { clbDao.activeIds(it) }
    }

    suspend fun deleteAll(category: ClipboardCategory, skipPinned: Boolean): List<Int> = markDeleted {
        val ids = when (category) {
            is ClipboardCategory.Custom -> intArrayOf()
            ClipboardCategory.All -> if (skipPinned) clbDao.findUnpinnedIds() else clbDao.findAllIds()
            ClipboardCategory.Favorites -> if (skipPinned) intArrayOf() else clbDao.findPinnedIds()
            ClipboardCategory.Local -> clbDao.findUnpinnedTextEntryIdsBySource(ClipboardEntry.SOURCE_LOCAL)
            ClipboardCategory.Remote -> if (skipPinned) {
                clbDao.findUnpinnedEntryIdsBySource(ClipboardEntry.SOURCE_REMOTE)
            } else {
                clbDao.findAllEntryIdsBySource(ClipboardEntry.SOURCE_REMOTE)
            }
            ClipboardCategory.Media -> if (skipPinned) {
                clbDao.findUnpinnedMediaEntryIds()
            } else {
                clbDao.findAllMediaEntryIds()
            }
        }
        ids.toList()
    }

    private suspend fun markDeleted(resolve: suspend () -> List<Int>): List<Int> = mutex.withLock {
        val ids = clbDb.withTransaction {
            val active = resolve()
            active.chunked(ID_BATCH_SIZE).forEach { clbDao.markAsDeleted(it) }
            active
        }
        if (lastEntry?.id?.let { it in ids } == true) clearLastEntry()
        updateItemCount()
        ids
    }

    suspend fun undoDelete(ids: List<Int>) = mutex.withLock {
        clbDb.withTransaction {
            ids.chunked(ID_BATCH_SIZE).forEach { clbDao.undoDelete(it) }
        }
        updateItemCount()
    }

    // Clipboard history owns database rows, not the source documents referenced by their URIs.
    suspend fun finishDelete(ids: List<Int>): Set<String> = mutex.withLock {
        val suppressed = linkedSetOf<String>()
        val removedMedia = clbDb.withTransaction {
            var removed = false
            ids.chunked(ID_BATCH_SIZE).forEach { batch ->
                clbDao.deletedBySource(batch, ClipboardEntry.SOURCE_REMOTE)
                    .mapNotNullTo(suppressed) { it.remoteSuppressionContent() }
                if (!removed) removed = clbDao.hasDeletedMedia(batch)
                clbDao.realDelete(batch)
            }
            removed
        }
        if (removedMedia) pruneMediaCache()
        suppressed
    }

    suspend fun clearHistory() = mutex.withLock {
        clbDao.clearUnfiled()
        clearLastEntry()
        pruneMediaCache()
        updateItemCount()
    }

    suspend fun importRemoteEntry(
        text: String,
        attachment: Boolean,
        originalText: String = "",
        originalRootUri: String = "",
        type: String = android.content.ClipDescription.MIMETYPE_TEXT_PLAIN,
        timestamp: Long = System.currentTimeMillis(),
        sensitive: Boolean = false,
        notifyListeners: Boolean = false
    ): ClipboardEntry? {
        if (text.isBlank()) return null
        return mutex.withLock {
            insertOrUpdateEntry(
                ClipboardEntry(
                    text = text,
                    originalText = originalText,
                    originalRootUri = originalRootUri,
                    timestamp = timestamp,
                    type = type,
                    source = ClipboardEntry.SOURCE_REMOTE,
                    attachment = attachment,
                    sensitive = sensitive
                ),
                notifyListeners = notifyListeners
            )
        }
    }

    suspend fun importLocalEntry(
        text: String,
        attachment: Boolean,
        type: String = android.content.ClipDescription.MIMETYPE_TEXT_PLAIN,
        timestamp: Long = System.currentTimeMillis(),
        sensitive: Boolean = false,
        notifyListeners: Boolean = true
    ): ClipboardEntry? {
        if (text.isBlank() || !enabledPref.getValue()) return null
        return mutex.withLock {
            insertOrUpdateEntry(
                ClipboardEntry(
                    text = text,
                    timestamp = timestamp,
                    type = type,
                    source = ClipboardEntry.SOURCE_LOCAL,
                    attachment = attachment,
                    sensitive = sensitive
                ),
                notifyListeners = notifyListeners
            )
        }
    }

    private var lastClipTimestamp = -1L
    private var lastClipHash = 0

    override fun onPrimaryClipChanged() {
        val clip = clipboardManager.primaryClip ?: return
        /**
         * skip duplicate ClipData
         * https://developer.android.com/reference/android/content/ClipboardManager.OnPrimaryClipChangedListener#onPrimaryClipChanged()
         */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val timestamp = clip.description.timestamp
            if (timestamp == lastClipTimestamp) return
            lastClipTimestamp = timestamp
        } else {
            val timestamp = System.currentTimeMillis()
            val hash = clip.hashCode()
            if (timestamp - lastClipTimestamp < 100L && hash == lastClipHash) return
            lastClipTimestamp = timestamp
            lastClipHash = hash
        }
        launch {
            mutex.withLock {
                val entry = ClipboardEntry.fromClipData(clip, transformer) ?: return@withLock
                insertOrUpdateEntry(entry, notifyListeners = true)
            }
        }
    }

    private suspend fun removeOutdated(): Boolean {
        clbDao.trimTextHistory(ClipboardEntry.SOURCE_LOCAL, localLimitPref.getValue().coerceAtLeast(0))
        clbDao.trimTextHistory(ClipboardEntry.SOURCE_REMOTE, remoteLimitPref.getValue().coerceAtLeast(0))
        return clbDao.trimMediaHistory(mediaLimitPref.getValue().coerceAtLeast(0)) > 0
    }

    private fun ClipboardEntry.remoteSuppressionContent(): String? {
        if (source != ClipboardEntry.SOURCE_REMOTE) return null
        if (isUriEntry()) {
            return originalText.takeIf { ClipboardContent.isDocumentUri(it) } ?: text
        }
        return originalText.ifBlank { text }.takeIf { it.isNotBlank() }
    }

}
