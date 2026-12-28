/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface ClipboardDao {
    @Insert
    suspend fun insert(clipboardEntry: ClipboardEntry): Long

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET text=:text WHERE id=:id")
    suspend fun updateText(id: Int, text: String)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET timestamp=:timestamp WHERE id=:id")
    suspend fun updateTime(id: Int, timestamp: Long)

    @Query("SELECT COUNT(*) FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0")
    suspend fun itemCount(): Int

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE id=:id AND deleted=0 LIMIT 1")
    suspend fun get(id: Int): ClipboardEntry?

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE rowId=:rowId AND deleted=0 LIMIT 1")
    suspend fun get(rowId: Long): ClipboardEntry?

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 ORDER BY pinned DESC, timestamp DESC")
    fun allEntries(): PagingSource<Int, ClipboardEntry>

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 ORDER BY timestamp DESC")
    fun favoriteEntries(): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE source=:source AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' AND pinned=0 AND deleted=0 " +
                "ORDER BY timestamp DESC"
    )
    fun textEntriesBySource(source: String): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE source=:source AND deleted=0 " +
                "ORDER BY pinned DESC, timestamp DESC"
    )
    fun entriesBySource(source: String): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE (text LIKE 'content://%' OR text LIKE 'file://%') AND deleted=0 " +
                "ORDER BY pinned DESC, timestamp DESC"
    )
    fun mediaEntries(): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE text=:text AND sensitive=:sensitive AND source=:source AND deleted=0 LIMIT 1"
    )
    suspend fun find(
        text: String,
        sensitive: Boolean = false,
        source: String = ClipboardEntry.SOURCE_LOCAL
    ): ClipboardEntry?

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0")
    suspend fun findAllIds(): IntArray

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0")
    suspend fun findUnpinnedIds(): IntArray

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0")
    suspend fun findPinnedIds(): IntArray

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND pinned=0 AND deleted=0)"
    )
    suspend fun haveUnpinnedTextEntriesBySource(source: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0)"
    )
    suspend fun haveUnpinnedEntriesBySource(source: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE (text LIKE 'content://%' OR text LIKE 'file://%') AND pinned=0 AND deleted=0)"
    )
    suspend fun haveUnpinnedMediaEntries(): Boolean

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND deleted=0"
    )
    suspend fun findAllEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND pinned=0 AND deleted=0"
    )
    suspend fun findUnpinnedTextEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0"
    )
    suspend fun findUnpinnedEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE (text LIKE 'content://%' OR text LIKE 'file://%') AND deleted=0"
    )
    suspend fun findAllMediaEntryIds(): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE (text LIKE 'content://%' OR text LIKE 'file://%') AND pinned=0 AND deleted=0"
    )
    suspend fun findUnpinnedMediaEntryIds(): IntArray

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0 " +
            "AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchTextEntriesBySource(source: String, query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND deleted=0 " +
            "AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchAllTextBySource(source: String, query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE deleted=0 " +
            "AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchTextEntries(query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE pinned=1 AND deleted=0 " +
            "AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchFavoriteTextEntries(query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND text NOT LIKE 'content://%' AND text NOT LIKE 'file://%' " +
            "AND pinned=0 AND deleted=0"
    )
    suspend fun getAllUnpinnedTextEntriesBySource(source: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE (text LIKE 'content://%' OR text LIKE 'file://%') AND pinned=0 AND deleted=0"
    )
    suspend fun getAllUnpinnedMediaEntries(): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE (text LIKE 'content://%' OR text LIKE 'file://%') AND deleted=0"
    )
    suspend fun getAllMediaEntries(): List<ClipboardEntry>

    // Soft-deleted rows still need their files if the user taps Undo.
    @Query("SELECT text FROM ${ClipboardEntry.TABLE_NAME} WHERE text LIKE 'content://%'")
    suspend fun retainedContentUris(): List<String>

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET pinned=:pinned WHERE id IN (:ids) AND deleted=0")
    suspend fun updatePinStatusForIds(ids: List<Int>, pinned: Boolean)

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE id IN (:ids) AND deleted=0")
    suspend fun activeIds(ids: List<Int>): List<Int>

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=1 WHERE id IN (:ids)")
    suspend fun markAsDeleted(ids: List<Int>)

    @Query("DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE id IN (:ids) AND pinned=0 AND deleted=0")
    suspend fun trimHistory(ids: List<Int>)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=0 WHERE id in (:ids) AND deleted=1")
    suspend fun undoDelete(ids: List<Int>)

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=1 AND source=:source AND id IN (:ids)")
    suspend fun deletedBySource(ids: List<Int>, source: String): List<ClipboardEntry>

    @Query("DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=1 AND id IN (:ids)")
    suspend fun realDelete(ids: List<Int>)
}
