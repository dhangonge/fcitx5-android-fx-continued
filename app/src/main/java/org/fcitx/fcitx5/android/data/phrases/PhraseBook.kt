/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.phrases

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID

@Serializable
internal data class PhraseGroup(val id: String, val name: String)

@Serializable
internal data class SavedPhrase(
    val id: String,
    val title: String,
    val body: String,
    val groupId: String?,
    val pinned: Boolean
)

@Serializable
internal data class PhraseBook(
    val version: Int,
    val groups: List<PhraseGroup>,
    val phrases: List<SavedPhrase>
) {
    companion object {
        val Empty = PhraseBook(1, emptyList(), emptyList())
        private const val MAX_BYTES = 8 * 1024 * 1024
        fun newId() = UUID.randomUUID().toString()

        fun read(input: InputStream): PhraseBook {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_BYTES)
                output.write(buffer, 0, count)
            }
            val text = output.toByteArray().decodeToString(throwOnInvalidSequence = true)
            return Json.decodeFromString<PhraseBook>(text).checked()
        }
    }

    private fun checked(): PhraseBook {
        require(version == 1)
        val groupIds = HashSet<String>()
        val names = HashSet<String>()
        groups.forEach {
            require(it.id.isNotBlank() && groupIds.add(it.id))
            require(it.name.isNotBlank() && names.add(it.name.trim().lowercase()))
        }
        val ids = HashSet<String>()
        phrases.forEach {
            require(it.id.isNotBlank() && ids.add(it.id))
            require(it.body.isNotBlank() && (it.groupId == null || it.groupId in groupIds))
        }
        return this
    }

    fun bytes(): ByteArray = Json.encodeToString(checked()).encodeToByteArray(throwOnInvalidSequence = true)
        .also { require(it.size <= MAX_BYTES) }

    fun filter(group: String?, query: String = ""): List<SavedPhrase> {
        val needle = query.trim()
        return phrases.filter {
            (group == null || it.groupId == group) &&
                (needle.isEmpty() || it.title.contains(needle, true) || it.body.contains(needle, true))
        }.sortedByDescending { it.pinned }
    }

    fun save(phrase: SavedPhrase, original: SavedPhrase?): PhraseBook {
        val previous = phrases.firstOrNull { it.id == phrase.id }
        require(previous == original)
        return copy(phrases = if (previous == null) listOf(phrase) + phrases
            else phrases.map { if (it.id == phrase.id) phrase else it })
    }

    fun delete(phrase: SavedPhrase): PhraseBook {
        require(phrase in phrases)
        return copy(phrases = phrases - phrase)
    }

    fun setGroup(id: String?, name: String): PhraseBook {
        val group = PhraseGroup(id ?: newId(), name.trim())
        require(id == null || groups.any { it.id == id })
        return copy(groups = if (id == null) groups + group else groups.map { if (it.id == id) group else it })
            .checked()
    }

    fun removeGroup(id: String) = copy(
        groups = groups.filterNot { it.id == id },
        phrases = phrases.map { if (it.groupId == id) it.copy(groupId = null) else it }
    )

    /** Reorder only the visible section. Other groups and the other pin state keep their slots. */
    fun reorder(group: String?, orderedIds: List<String>): PhraseBook {
        val visible = filter(group)
        val byId = visible.associateBy { it.id }
        require(orderedIds.size == byId.size && orderedIds.toSet() == byId.keys)
        val sorted = orderedIds.map(byId::getValue)
        require(sorted.indices.all { sorted[it].pinned == visible[it].pinned })
        val queues = sorted.groupBy { it.pinned }.mapValues { it.value.iterator() }
        return copy(phrases = phrases.map { if (it.id in byId) queues.getValue(it.pinned).next() else it })
    }

    /** A repeated import is idempotent. Diverged edits of the same ID both survive. */
    fun merge(other: PhraseBook): PhraseBook {
        other.checked()
        val mergedGroups = groups.toMutableList()
        val groupIds = groups.mapTo(HashSet()) { it.id }
        val byName = groups.associateBy { it.name.trim().lowercase() }
        val mapping = other.groups.associate { item ->
            val matching = byName[item.name.trim().lowercase()]
            val result = matching ?: item.copy(id = if (groupIds.add(item.id)) item.id else newId())
                .also(mergedGroups::add)
            item.id to result.id
        }
        val merged = phrases.toMutableList()
        val ids = phrases.mapTo(HashSet()) { it.id }
        val contents = phrases.mapTo(HashSet()) { Triple(it.groupId, it.title, it.body) }
        other.phrases.forEach {
            val group = it.groupId?.let(mapping::getValue)
            if (contents.add(Triple(group, it.title, it.body))) {
                merged.add(it.copy(id = if (ids.add(it.id)) it.id else newId(), groupId = group))
            }
        }
        return copy(groups = mergedGroups, phrases = merged).checked()
    }
}
