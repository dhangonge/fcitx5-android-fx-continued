/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.config

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.utils.AtomicFileCommit
import java.io.File

internal object ButtonLayoutEditor {
    private val json = Json { prettyPrint = true }
    private val fixedIds = setOf("toolbar_toggle", "hide_keyboard", "more", "input_method_options")
    val builtInIds get() = ButtonAction.allConfigurableActions.mapTo(mutableSetOf()) { it.id } + fixedIds

    fun load(): ButtonsLayoutConfig {
        val config = ConfigProviders.readButtonsLayoutConfig<ButtonsLayoutConfig>()?.value
            ?: ButtonsLayoutConfig.default()
        return prepare(config, builtInIds)
    }

    fun prepare(config: ButtonsLayoutConfig, actions: Collection<String>): ButtonsLayoutConfig {
        val seen = fixedIds.toMutableSet()
        fun unique(buttons: List<ConfigurableButton>) = buttons.filter { seen.add(it.id) }
        val toolbar = unique(config.kawaiiBarButtons)
        val menu = unique(config.statusAreaButtons)
        val available = unique(config.availableButtons) +
            actions.filter { seen.add(it) }.map { ConfigurableButton(it) }
        return config.copy(kawaiiBarButtons = toolbar, statusAreaButtons = menu, availableButtons = available)
    }

    /** A gap is measured before removing the source, including the gap after the last item. */
    fun insertionIndex(
        source: List<ConfigurableButton>, index: Int, target: List<ConfigurableButton>, gap: Int
    ): Int? {
        if (index !in source.indices) return null
        val before = gap.coerceIn(0, target.size)
        if (source !== target) return before
        val after = if (index < before) before - 1 else before
        return after.takeUnless { it == index }
    }

    fun save(config: ButtonsLayoutConfig, file: File? = ConfigProviders.provider.buttonsLayoutConfigFile()) {
        val target = requireNotNull(file) { "ButtonsLayout.json" }
        fun ConfigurableButton.portable() = if (icon == null) this else copy(icon = ButtonIconFile.toRelative(icon))
        val portable = config.copy(
            kawaiiBarButtons = config.kawaiiBarButtons.map { it.portable() },
            statusAreaButtons = config.statusAreaButtons.map { it.portable() },
            availableButtons = config.availableButtons.map { it.portable() },
            toolbarToggleButton = config.toolbarToggleButton.portable(),
            hideKeyboardButton = config.hideKeyboardButton.portable()
        )
        AtomicFileCommit.writeText(target, json.encodeToString(portable) + "\n")
    }

    fun iconFiles(config: ButtonsLayoutConfig): Set<String> {
        val buttons = config.kawaiiBarButtons + config.statusAreaButtons + config.availableButtons +
            listOf(config.toolbarToggleButton, config.hideKeyboardButton)
        return buttons.mapNotNull { it.icon }
            .filter(ButtonIconFile::isFileIcon)
            .map { ButtonIconFile.toRelative(it).removePrefix("${ButtonIconFile.PREFIX}${ButtonIconFile.DIR}/") }
            .filter { '/' !in it && it.isNotEmpty() && it != "." && it != ".." }
            .toSet()
    }
}

/** Only a drop inside the keyboard commits a preview. Closing mid-drag keeps prior drops. */
internal class ButtonLayoutDraft(initial: ButtonsLayoutConfig) {
    var confirmed = initial
        private set
    val toolbar = initial.kawaiiBarButtons.toMutableList()
    val menu = initial.statusAreaButtons.toMutableList()
    val available = initial.availableButtons.toMutableList()

    fun drop() {
        confirmed = confirmed.copy(
            kawaiiBarButtons = toolbar.toList(),
            statusAreaButtons = menu.toList(),
            availableButtons = available.toList()
        )
    }

    fun cancel() {
        fun MutableList<ConfigurableButton>.restore(saved: List<ConfigurableButton>) {
            clear()
            addAll(saved)
        }
        toolbar.restore(confirmed.kawaiiBarButtons)
        menu.restore(confirmed.statusAreaButtons)
        available.restore(confirmed.availableButtons)
    }
}
