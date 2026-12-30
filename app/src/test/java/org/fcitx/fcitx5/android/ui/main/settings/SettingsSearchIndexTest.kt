/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsCatalog
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsTarget
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsSearchEntry
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsSearchIndex
import org.junit.Assert.*
import org.junit.Test

class SettingsSearchIndexTest {
    private fun localizedIndex(locale: String): SettingsSearchIndex {
        val root = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val strings = mutableMapOf<String, String>()
        listOf("values", locale).distinct().forEach { folder ->
            File(root, folder).listFiles { file -> file.extension == "xml" }!!.forEach { file ->
                val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i)
                    strings[node.attributes.getNamedItem("name").nodeValue] = node.textContent
                }
            }
        }
        val ids = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        return SettingsSearchIndex.fromCatalog { id -> strings.getValue(ids.getValue(id)) }
    }

    @Test fun colloquialChineseAndOldNamesFindExpectedDestinations() {
        val index = localizedIndex("values-zh-rCN")
        val cases = mapOf("震动" to "haptic_on_keypress", "剪切板" to "clipboard_enable", "麦克风" to "preferred_voice_input", "改键" to "tool_text_layout_editor", "候选栏" to "horizontal_candidate_style", "备份" to "action_export_user_data", "更新" to "action_check_update", "附加组件" to "home_addons", "插件" to "home_plugins")
        cases.forEach { (query, id) -> assertTrue("$query must find $id", index.search(query).any { it.entry.id == id }) }
        assertEquals("keyboard_height_percent", index.search("keyboard_height_percent_landscape").single().entry.focusKey)
    }

    @Test fun allLocalesBuildStaticIndexWithoutPrivateData() {
        listOf("values", "values-zh-rCN", "values-zh-rTW").forEach { locale ->
            val index = localizedIndex(locale)
            val expectedIds = SettingsCatalog.home.map { "home_${it.id}" } +
                SettingsCatalog.items.map { it.key } + SettingsCatalog.actions.map { it.key } +
                listOf("developer", "icon_theme")
            assertEquals(expectedIds.toSet(), index.entries.map { it.id }.toSet())
            assertEquals(index.entries.size, index.entries.map { it.id }.toSet().size)
            assertTrue(index.entries.all { it.title.isNotBlank() && it.breadcrumb.isNotBlank() })
            assertTrue(index.entries.any { it.target == SettingsTarget.Activity(SettingsTarget.ActivityId.ICON_THEME) })
            val focused = index.entries.mapNotNull { it.focusKey }.toSet()
            assertEquals((SettingsCatalog.items.map { it.key } + SettingsCatalog.actions.map { it.key }).toSet(), focused)
            assertTrue(index.search("private-user-dictionary-name").isEmpty())
            assertTrue(index.search(" ").isEmpty())
        }
    }

    @Test fun highlightFirstCandidateIsSearchable() {
        val result = localizedIndex("values-zh-rCN").search("高亮第一个候选").first().entry
        assertEquals("highlight_first_candidate", result.focusKey)
        assertEquals(SettingsTarget.Route("candidates"), result.target)
    }

    @Test fun swipeSearchFocusesTheCandidateBarSwitch() {
        val row = localizedIndex("values-zh-rCN").search("滑动翻页").first().entry
        assertEquals(SettingsTarget.Route("candidates"), row.target)
        assertEquals("swipe_candidate_pages", row.focusKey)
    }

    @Test fun swipeDirectionSearchFindsBothVisibleAndHiddenSymbolControls() {
        mapOf(
            "values" to listOf("Swipe up", "Swipe down"),
            "values-zh-rCN" to listOf("上滑", "下划", "符号位置"),
            "values-zh-rTW" to listOf("下滑", "上划", "符號位置")
        ).forEach { (locale, terms) ->
            val index = localizedIndex(locale)
            for (term in terms) {
                val targets = index.search(term).associate { it.entry.focusKey to it.entry.target }
                assertEquals(SettingsTarget.Section("keys"), targets["swipe_symbol_behavior"])
                assertEquals(SettingsTarget.Route("theme"), targets["punctuation_position"])
            }
        }
    }

    @Test fun touchCorrectionSearchFocusesTheKeySetting() {
        mapOf(
            "values" to "Pinyin touch correction",
            "values-zh-rCN" to "拼音触点纠错",
            "values-zh-rTW" to "拼音觸點糾錯"
        ).forEach { (locale, query) ->
            val row = localizedIndex(locale).search(query).first().entry
            assertEquals(SettingsTarget.Section("keys"), row.target)
            assertEquals("pinyin_touch_correction", row.focusKey)
        }
    }

    @Test fun rimePageSizeSearchFindsTheExplanationInAllLocales() {
        for (locale in listOf("values", "values-zh-rCN", "values-zh-rTW")) {
            val index = localizedIndex(locale)
            for (query in listOf("Rime", "page_size")) {
                val row = index.search(query).first().entry
                assertEquals(SettingsTarget.Route("candidates"), row.target)
                assertEquals("candidate_page_help", row.focusKey)
            }
        }
    }

    @Test fun independentWindowResultsIncludeTheirParentPage() {
        listOf("values", "values-zh-rCN", "values-zh-rTW").forEach { locale ->
            val entries = localizedIndex(locale).entries
            val page = entries.single { it.id == "home_candidates" }
            val window = entries.single { it.focusKey == "show_candidates_window" }
            assertEquals(page.target, window.target)
            assertTrue(window.breadcrumb.startsWith("${page.breadcrumb} › "))
        }
    }

    @Test fun numberRowSearchOpensTheToolbarAndFocusesTheSwitch() {
        mapOf(
            "values" to "Always show a number row",
            "values-zh-rCN" to "常驻数字行",
            "values-zh-rTW" to "常駐數字列"
        ).forEach { (locale, title) ->
            val row = localizedIndex(locale).search(title).first().entry
            assertEquals(SettingsTarget.Section("toolbar"), row.target)
            assertEquals("show_number_row", row.focusKey)
        }
    }

    @Test fun keepingClipboardOrderIsDiscoverableInAllLocales() {
        mapOf(
            "values" to "Keep clipboard history in order",
            "values-zh-rCN" to "保持剪贴板原顺序",
            "values-zh-rTW" to "保持剪貼簿原順序"
        ).forEach { (locale, title) ->
            val row = localizedIndex(locale).search(title).first().entry
            assertEquals(SettingsTarget.Route("clipboard"), row.target)
            assertEquals("clipboard_keep_order", row.focusKey)
        }
    }

    @Test fun customSoundOpensFeedbackWithoutLaunchingAFilePicker() {
        val row = localizedIndex("values-zh-rCN").search("自定义按键音").first().entry
        assertEquals(SettingsTarget.Section("feedback"), row.target)
        assertEquals("custom_key_sound", row.focusKey)
    }

    @Test fun dangerousActionsOnlyDescribeNavigationAndFocus() {
        val index = localizedIndex("values-zh-rCN")
        val dangerous = setOf("tool_web_editor_bridge", "action_browse_user_data", "action_export_user_data", "action_import_user_data", "action_restart_fcitx", "action_rebuild_data", "action_clear_clipboard", "action_heap_dump")
        assertEquals(dangerous, index.entries.filter { it.dangerous }.map { it.id }.toSet())
        index.entries.filter { it.dangerous }.forEach { assertEquals(it.id, it.focusKey); assertFalse(it.target is SettingsTarget.Activity) }
    }

    @Test fun rankAndUnicodeNormalizationAreDeterministic() {
        fun entry(id: String, title: String, path: String = "Other", aliases: List<String> = emptyList()) = SettingsSearchEntry(id, title, path, aliases, SettingsTarget.Route("about"))
        val index = SettingsSearchIndex(listOf(entry("path", "Other", "Settings › foo"), entry("alias", "Different", aliases = listOf("foo")), entry("contains", "A foo setting"), entry("prefix", "Foo bar"), entry("exact", "ＦＯＯ")))
        assertEquals(listOf("exact", "prefix", "contains", "alias", "path"), index.search("  FOO  ").map { it.entry.id })
        assertEquals("foo bar", SettingsSearchIndex.normalize(" ＦＯＯ\t  BAR "))
    }
}
