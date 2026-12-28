/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.annotation.Keep
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDao
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.normalizeClipboardText
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.originalClipboardTextOrEmpty
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.stageForCommit
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.toClipboardUriOrNull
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
            mutex.withLock { clbDb.withTransaction { removeOutdated() } }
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

    private fun normalizeEntry(entry: ClipboardEntry): ClipboardEntry {
        if (entry.text.startsWith("content://") || entry.text.startsWith("file://")) {
            // For URI entries (like clipboard images), try to stage the content
            // so we have a local copy with proper permissions
            val staged = normalizeClipboardText(appContext, entry.text)
            return if (staged == entry.text) {
                // Staging failed - check if this is an ExternalStorageProvider tree URI
                // that we can handle by extracting the file path directly
                val treeUri = entry.text.toClipboardUriOrNull()
                if (treeUri != null && isExternalStorageProviderTreeUri(treeUri)) {
                    val filePath = extractFilePathFromTreeUri(treeUri)
                    if (filePath != null) {
                        val stagedFromPath = normalizeClipboardText(appContext, "file://$filePath")
                        if (stagedFromPath != entry.text && !stagedFromPath.startsWith("content://com.android.externalstorage")) {
                            return entry.copy(text = stagedFromPath)
                        }
                    }
                }
                // Staging failed or returned same URI, keep original
                entry
            } else {
                // Staging succeeded, use FileProvider URI
                entry.copy(text = staged)
            }
        }
        val normalizedText = normalizeClipboardText(appContext, entry.text)
        val normalizedOriginalText = when {
            entry.originalText.isNotEmpty() -> entry.originalText
            normalizedText == entry.text -> ""
            else -> originalClipboardTextOrEmpty(entry.text, normalizedText)
        }
        return if (normalizedText == entry.text && normalizedOriginalText == entry.originalText) {
            entry
        } else {
            entry.copy(text = normalizedText, originalText = normalizedOriginalText)
        }
    }

    private fun isExternalStorageProviderTreeUri(uri: Uri): Boolean {
        return uri.authority == "com.android.externalstorage.documents" &&
                uri.path?.startsWith("/tree/") == true
    }

    private fun extractFilePathFromTreeUri(treeUri: Uri): String? {
        // Tree URI format: content://com.android.externalstorage.documents/tree/primary%3ADownload%2FFcitx5-clipboard/document/primary%3ADownload%2FFcitx5-clipboard%2FImage.png
        // Document ID format: primary:Download/Fcitx5-clipboard/Image.png
        val documentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            Timber.w("Failed to get clipboard document ID: %s", e.javaClass.simpleName)
            return null
        }
        val parts = documentId.split(":", limit = 2)
        if (parts.size != 2) return null
        val (volume, relativePath) = parts[0] to parts[1]
        return when {
            volume.equals("primary", ignoreCase = true) -> {
                if (relativePath.isBlank()) {
                    "/storage/emulated/0"
                } else {
                    "/storage/emulated/0/$relativePath"
                }
            }
            else -> "/storage/$volume/$relativePath"
        }
    }

    private suspend fun insertOrUpdateEntry(
        entry: ClipboardEntry,
        notifyListeners: Boolean
    ): ClipboardEntry {
        val normalizedEntry = normalizeEntry(entry)
        if (normalizedEntry.text.isBlank()) return normalizedEntry
        return try {
            clbDao.find(normalizedEntry.text, normalizedEntry.sensitive, normalizedEntry.source)?.let {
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
                val insertedEntry = clbDb.withTransaction {
                    val rowId = clbDao.insert(normalizedEntry)
                    removeOutdated()
                    // new entry can be deleted immediately if clipboard limit == 0
                    clbDao.get(rowId) ?: normalizedEntry
                }
                if (notifyListeners) {
                    updateLastEntry(insertedEntry)
                }
                updateItemCount()
                insertedEntry
            }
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
            // allow wipe the database instead of crashing when downgrade
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .build()
        clbDao = clbDb.clipboardDao()
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(localLimitPref.key, localLimitPref.getValue())
        localLimitPref.registerOnChangeListener(limitListener)
        remoteLimitPref.registerOnChangeListener(limitListener)
        mediaLimitPref.registerOnChangeListener(limitListener)
        launch { updateItemCount() }
    }

    suspend fun get(id: Int) = clbDao.get(id)

    suspend fun haveUnpinned(category: ClipboardCategory) = when (category) {
        ClipboardCategory.All -> clbDao.findUnpinnedIds().isNotEmpty()
        ClipboardCategory.Favorites -> false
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
                if (!pinned) removeOutdated()
            }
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
        searchCategory = { target, normalizedQuery ->
            val text = when (target) {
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
            if (id == it.id) updateLastEntry(it.copy(text = text))
        }
        clbDao.updateText(id, text)
    }

    suspend fun deleteAll(ids: Collection<Int>) = markDeleted {
        ids.distinct().chunked(ID_BATCH_SIZE).flatMap { clbDao.activeIds(it) }
    }

    suspend fun deleteAll(category: ClipboardCategory, skipPinned: Boolean): List<Int> = markDeleted {
        val ids = when (category) {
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
    suspend fun finishDelete(ids: List<Int>): Set<String> = clbDb.withTransaction {
        val suppressed = linkedSetOf<String>()
        ids.chunked(ID_BATCH_SIZE).forEach { batch ->
            clbDao.deletedBySource(batch, ClipboardEntry.SOURCE_REMOTE)
                .mapNotNullTo(suppressed) { it.remoteSuppressionContent() }
            clbDao.realDelete(batch)
        }
        suppressed
    }

    suspend fun nukeTable() {
        withContext(coroutineContext) {
            clbDb.clearAllTables()
            clearLastEntry()
            updateItemCount()
        }
    }

    suspend fun importRemoteEntry(
        text: String,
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
                    sensitive = sensitive
                ),
                notifyListeners = notifyListeners
            )
        }
    }

    suspend fun importLocalEntry(
        text: String,
        type: String = android.content.ClipDescription.MIMETYPE_TEXT_PLAIN,
        timestamp: Long = System.currentTimeMillis(),
        sensitive: Boolean = false,
        notifyListeners: Boolean = true
    ): ClipboardEntry? {
        if (text.isBlank()) return null
        return mutex.withLock {
            insertOrUpdateEntry(
                ClipboardEntry(
                    text = text,
                    timestamp = timestamp,
                    type = type,
                    source = ClipboardEntry.SOURCE_LOCAL,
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
                // For URI entries (clipboard images), try to stage the content immediately
                // while we have clipboard permission, so we have a local copy
                var finalEntry = entry
                if (entry.isUriEntry() && entry.type.startsWith("image/")) {
                    val staged = stageForCommit(appContext, entry.text.toClipboardUriOrNull()!!)
                    if (staged != null) {
                        finalEntry = entry.copy(text = staged.uri.toString())
                        Timber.d("Staged clipboard image to local file")
                    } else {
                        Timber.w("Failed to stage clipboard image URI")
                    }
                }
                insertOrUpdateEntry(finalEntry, notifyListeners = true)
            }
        }
    }

    private suspend fun removeOutdated() {
        var deletedAny = false
        deletedAny = trimOutdatedEntries(
            clbDao.getAllUnpinnedTextEntriesBySource(ClipboardEntry.SOURCE_LOCAL),
            localLimitPref.getValue()
        ) || deletedAny
        deletedAny = trimOutdatedEntries(
            clbDao.getAllUnpinnedTextEntriesBySource(ClipboardEntry.SOURCE_REMOTE),
            remoteLimitPref.getValue()
        ) || deletedAny
        deletedAny = trimOutdatedEntries(
            clbDao.getAllUnpinnedMediaEntries(),
            mediaLimitPref.getValue()
        ) || deletedAny
        if (deletedAny) {
            updateItemCount()
        }
    }

    private suspend fun trimOutdatedEntries(entries: List<ClipboardEntry>, limit: Int): Boolean {
        if (entries.size <= limit) {
            return false
        }
        val retained = entries
            .sortedBy { it.id }
            .takeLast(limit.coerceAtLeast(0))
            .mapTo(hashSetOf()) { it.id }
        val toDelete = entries
            .asSequence()
            .map { it.id }
            .filter { it !in retained }
            .toList()
        if (toDelete.isEmpty()) {
            return false
        }
        toDelete.chunked(ID_BATCH_SIZE).forEach { clbDao.trimHistory(it) }
        return true
    }

    private fun ClipboardEntry.remoteSuppressionContent(): String? {
        if (source != ClipboardEntry.SOURCE_REMOTE) return null
        if (isUriEntry()) {
            return originalText
                .takeIf { it.startsWith("content://") || it.startsWith("file://") }
                ?: text.takeIf { it.startsWith("content://") || it.startsWith("file://") }
        }
        return text.takeIf { it.isNotBlank() }
    }

}
