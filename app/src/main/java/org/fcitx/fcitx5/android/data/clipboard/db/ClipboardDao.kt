/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

private const val UNFILED = "id NOT IN (SELECT entryId FROM clipboard_membership)"

@Dao
interface ClipboardDao {
    @Query("SELECT * FROM clipboard_group ORDER BY position, id")
    fun observeGroups(): Flow<List<ClipboardGroup>>

    @Query("SELECT * FROM clipboard_group ORDER BY position, id")
    suspend fun groups(): List<ClipboardGroup>

    @Query("SELECT name FROM clipboard_hidden_category")
    fun observeHidden(): Flow<List<String>>

    @Query("SELECT name FROM clipboard_hidden_category")
    suspend fun hidden(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun hide(category: HiddenClipboardCategory)

    @Query("DELETE FROM clipboard_hidden_category WHERE name=:name")
    suspend fun show(name: String)

    @Insert
    suspend fun createGroup(group: ClipboardGroup): Long

    @Query("UPDATE clipboard_group SET name=:name WHERE id=:id")
    suspend fun renameGroup(id: Long, name: String): Int

    @Query("DELETE FROM clipboard_group WHERE id=:id")
    suspend fun removeGroup(id: Long)

    @Query("UPDATE clipboard_group SET position=:position WHERE id=:id")
    suspend fun moveGroup(id: Long, position: Int)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addToGroup(rows: List<ClipboardMembership>)

    @Query("DELETE FROM clipboard_membership WHERE groupId=:groupId AND entryId IN (:ids)")
    suspend fun removeFromGroup(groupId: Long, ids: List<Int>)

    @Query("SELECT groupId FROM clipboard_membership WHERE entryId=:id")
    suspend fun groupsForEntry(id: Int): List<Long>

    @Query("SELECT * FROM clipboard WHERE deleted=0 AND attachment=1 AND id IN (:ids)")
    suspend fun selectedAttachments(ids: List<Int>): List<ClipboardEntry>

    @Query("UPDATE clipboard SET text=:uri WHERE id=:id AND attachment=1 AND deleted=0")
    suspend fun retainAttachment(id: Int, uri: String)

    @Query(
        "SELECT c.* FROM clipboard c INNER JOIN clipboard_membership m ON c.id=m.entryId " +
            "WHERE m.groupId=:groupId AND c.deleted=0 ORDER BY c.pinned DESC, c.timestamp DESC"
    )
    fun groupEntries(groupId: Long): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT c.* FROM clipboard c INNER JOIN clipboard_membership m ON c.id=m.entryId " +
            "WHERE m.groupId=:groupId AND c.deleted=0 AND (c.attachment=1 OR instr(lower(c.text), lower(:query))>0) " +
            "ORDER BY c.timestamp DESC"
    )
    suspend fun searchGroup(groupId: Long, query: String): List<ClipboardEntry>

    @Query("DELETE FROM clipboard WHERE $UNFILED")
    suspend fun clearUnfiled()


    @Insert
    suspend fun insert(clipboardEntry: ClipboardEntry): Long

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET text=:text WHERE id=:id AND attachment=0")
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
                "WHERE source=:source AND attachment=0 AND pinned=0 AND deleted=0 " +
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
                "WHERE attachment=1 AND deleted=0 " +
                "ORDER BY pinned DESC, timestamp DESC"
    )
    fun mediaEntries(): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE (text=:text OR (:retained IS NOT NULL AND text=:retained)) " +
                "AND sensitive=:sensitive AND source=:source " +
                "AND attachment=:attachment AND deleted=0 LIMIT 1"
    )
    suspend fun find(
        text: String,
        sensitive: Boolean = false,
        source: String = ClipboardEntry.SOURCE_LOCAL,
        attachment: Boolean = false,
        retained: String? = null
    ): ClipboardEntry?

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 AND $UNFILED")
    suspend fun findAllIds(): IntArray

    @Query("SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0 AND $UNFILED)")
    suspend fun haveUnpinnedEntries(): Boolean

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0 AND $UNFILED")
    suspend fun findUnpinnedIds(): IntArray

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 AND $UNFILED")
    suspend fun findPinnedIds(): IntArray

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND attachment=0 " +
            "AND pinned=0 AND deleted=0 AND $UNFILED)"
    )
    suspend fun haveUnpinnedTextEntriesBySource(source: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0 AND $UNFILED)"
    )
    suspend fun haveUnpinnedEntriesBySource(source: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE attachment=1 AND pinned=0 AND deleted=0 AND $UNFILED)"
    )
    suspend fun haveUnpinnedMediaEntries(): Boolean

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND deleted=0 AND $UNFILED"
    )
    suspend fun findAllEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND attachment=0 " +
            "AND pinned=0 AND deleted=0 AND $UNFILED"
    )
    suspend fun findUnpinnedTextEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0 AND $UNFILED"
    )
    suspend fun findUnpinnedEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE attachment=1 AND deleted=0 AND $UNFILED"
    )
    suspend fun findAllMediaEntryIds(): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE attachment=1 AND pinned=0 AND deleted=0 AND $UNFILED"
    )
    suspend fun findUnpinnedMediaEntryIds(): IntArray

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0 " +
            "AND attachment=0 " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchTextEntriesBySource(source: String, query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND deleted=0 " +
            "AND attachment=0 " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchAllTextBySource(source: String, query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE deleted=0 " +
            "AND attachment=0 " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchTextEntries(query: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE pinned=1 AND deleted=0 " +
            "AND attachment=0 " +
            "AND instr(lower(text), lower(:query)) > 0 " +
            "ORDER BY timestamp DESC"
    )
    suspend fun searchFavoriteTextEntries(query: String): List<ClipboardEntry>

    // Retention follows insertion order, independently of the last copy or paste time.
    @Query(
        "DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE id IN (" +
            "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND attachment=0 AND pinned=0 AND deleted=0 AND $UNFILED " +
            "ORDER BY id DESC LIMIT -1 OFFSET :keep)"
    )
    suspend fun trimTextHistory(source: String, keep: Int): Int

    @Query(
        "DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE id IN (" +
            "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE attachment=1 AND pinned=0 AND deleted=0 AND $UNFILED " +
            "ORDER BY id DESC LIMIT -1 OFFSET :keep)"
    )
    suspend fun trimMediaHistory(keep: Int): Int

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE attachment=1 AND deleted=0"
    )
    suspend fun getAllMediaEntries(): List<ClipboardEntry>

    // Soft-deleted rows still need their files if the user taps Undo.
    @Query("SELECT text FROM ${ClipboardEntry.TABLE_NAME} WHERE attachment=1 AND text LIKE 'content://%'")
    suspend fun retainedContentUris(): List<String>

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET pinned=:pinned WHERE id IN (:ids) AND deleted=0")
    suspend fun updatePinStatusForIds(ids: List<Int>, pinned: Boolean)

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE id IN (:ids) AND deleted=0")
    suspend fun activeIds(ids: List<Int>): List<Int>

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=1 WHERE id IN (:ids)")
    suspend fun markAsDeleted(ids: List<Int>)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=0 WHERE id in (:ids) AND deleted=1")
    suspend fun undoDelete(ids: List<Int>)

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=1 AND source=:source AND id IN (:ids)")
    suspend fun deletedBySource(ids: List<Int>, source: String): List<ClipboardEntry>

    @Query("DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=1 AND id IN (:ids)")
    suspend fun realDelete(ids: List<Int>)

    @Query("SELECT EXISTS(SELECT 1 FROM clipboard WHERE deleted=1 AND attachment=1 AND id IN (:ids))")
    suspend fun hasDeletedMedia(ids: List<Int>): Boolean
}
