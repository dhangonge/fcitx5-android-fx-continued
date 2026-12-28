/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.search

import java.text.Normalizer
import java.util.Locale
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsTarget

/** Immutable, value-free search documents. A result describes navigation, never an action. */
data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val breadcrumb: String,
    val aliases: List<String>,
    val target: SettingsTarget,
    val focusKey: String? = null,
    val dangerous: Boolean = false
)

class SettingsSearchIndex(val entries: List<SettingsSearchEntry>) {
    data class Match(val entry: SettingsSearchEntry, val rank: Int)
    private data class Document(val entry: SettingsSearchEntry, val title: String, val path: String, val aliases: List<String>)
    private val documents = entries.map { Document(it, normalize(it.title), normalize(it.breadcrumb), it.aliases.map(::normalize)) }

    fun search(query: String): List<Match> {
        val term = normalize(query)
        if (term.isEmpty()) return emptyList()
        return documents.mapNotNull { doc ->
            val rank = when {
                doc.title == term -> 0
                doc.title.startsWith(term) -> 1
                term in doc.title -> 2
                doc.aliases.any { term in it } -> 3
                term in doc.path -> 4
                else -> return@mapNotNull null
            }
            Match(doc.entry, rank)
        }.sortedWith(compareBy<Match> { it.rank }.thenBy { normalize(it.entry.title) }.thenBy { it.entry.id })
    }

    companion object {
        fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

        /** Resource lookup is injected so the complete catalog can be tested on a plain JVM. */
        fun fromCatalog(text: (Int) -> String): SettingsSearchIndex {
            val aliases = mapOf(
                "input" to R.string.settings_search_alias_input,
                "layout" to R.string.settings_search_alias_layout,
                "keys" to R.string.settings_search_alias_keys,
                "candidates" to R.string.settings_search_alias_candidates,
                "window" to R.string.settings_search_alias_candidates,
                "voice" to R.string.settings_search_alias_voice,
                "theme" to R.string.settings_search_alias_theme,
                "icons" to R.string.settings_search_alias_icons,
                "feedback" to R.string.settings_search_alias_feedback,
                "toolbar" to R.string.settings_search_alias_toolbar,
                "clipboard" to R.string.settings_search_alias_clipboard,
                "symbols" to R.string.settings_search_alias_symbols,
                "backup" to R.string.settings_search_alias_backup,
                "addons" to R.string.settings_search_alias_addons,
                "plugins" to R.string.settings_search_alias_plugins,
                "advanced" to R.string.settings_search_alias_advanced,
                "about" to R.string.settings_search_alias_about,
                "developer" to R.string.settings_search_alias_developer
            ).mapValues { (_, resource) -> text(resource).split('|').filter(String::isNotBlank) }
            fun path(section: String): String {
                if (section == "window") {
                    return "${path("candidates")} › ${text(SettingsCatalog.sectionTitle(section))}"
                }
                val group = SettingsCatalog.home.firstOrNull { it.id == section }?.group ?: "system"
                return "${text(SettingsCatalog.groupTitles.getValue(group))} › ${text(SettingsCatalog.sectionTitle(section))}"
            }
            val documents = buildList {
                SettingsCatalog.home.forEach {
                    add(SettingsSearchEntry("home_${it.id}", text(it.title), path(it.id), aliases[it.id].orEmpty(), it.target))
                }
                SettingsCatalog.items.forEach {
                    val extra = when (it.key) {
                        "swipe_symbol_behavior", "punctuation_position" ->
                            text(R.string.settings_search_alias_swipe_symbols).split('|')
                        else -> emptyList()
                    }
                    add(SettingsSearchEntry(it.key, text(it.title), path(it.section), aliases[it.section].orEmpty() + it.secondaryKeys + extra, it.target, it.key))
                }
                SettingsCatalog.actions.forEach {
                    val extra = when (it.key) {
                        "action_check_update" -> listOf(text(R.string.settings_search_alias_update))
                        "candidate_page_help" -> listOf("Rime", "menu.page_size", text(R.string.candidate_page_help_summary))
                        else -> emptyList()
                    }
                    add(SettingsSearchEntry(it.key, text(it.title), path(it.section), aliases[it.section].orEmpty() + extra, it.target, it.key, it.dangerous))
                }
                add(SettingsSearchEntry("developer", text(R.string.developer), path("developer"), aliases["developer"].orEmpty(), SettingsTarget.Route("developer")))
                add(SettingsSearchEntry("icon_theme", text(R.string.icon_theme), path("icons"), aliases["icons"].orEmpty(), SettingsTarget.Activity(SettingsTarget.ActivityId.ICON_THEME)))
            }
            return SettingsSearchIndex(documents)
        }
    }
}
