/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.input.config.ButtonsLayoutConfig
import org.fcitx.fcitx5.android.input.config.ConfigurableButton

/** The two add buttons delimit the sections. Crossing one changes sections without changing the item. */
internal class ButtonGrid(config: ButtonsLayoutConfig) {
    sealed interface Item
    data class Button(val value: ConfigurableButton) : Item
    enum class Add : Item { Toolbar, Menu }

    private val items = mutableListOf<Item>().apply {
        add(Button(config.toolbarToggleButton))
        add(Button(config.hideKeyboardButton))
        config.kawaiiBarButtons.mapTo(this, ::Button)
        add(Add.Toolbar)
        config.statusAreaButtons.mapTo(this, ::Button)
        add(Add.Menu)
        config.availableButtons.mapTo(this, ::Button)
    }

    val size get() = items.size
    val availableStart get() = items.indexOf(Add.Menu) + 1
    val ids get() = items.filterIsInstance<Button>().map { it.value.id }.toSet()

    operator fun get(position: Int) = items.getOrNull(position)
    fun indexOf(add: Add) = items.indexOf(add)
    fun buttonAt(position: Int) = (get(position) as? Button)?.value
    fun canDrag(position: Int) = position >= 2 && buttonAt(position) != null

    fun move(from: Int, to: Int): Boolean {
        if (!canDrag(from) || to !in 2 until size || from == to) return false
        items.add(to, items.removeAt(from))
        return true
    }

    fun edit(position: Int, button: ConfigurableButton) {
        if (items[position] is Add) items.add(position, Button(button)) else items[position] = Button(button)
    }

    fun remove(position: Int) {
        require(canDrag(position))
        items.removeAt(position)
    }

    fun snapshot(): ButtonsLayoutConfig {
        val toolbarEnd = indexOf(Add.Toolbar)
        val menuEnd = indexOf(Add.Menu)
        fun section(start: Int, end: Int) = items.subList(start, end).map { (it as Button).value }
        return ButtonsLayoutConfig(
            toolbarToggleButton = requireNotNull(buttonAt(0)),
            hideKeyboardButton = requireNotNull(buttonAt(1)),
            kawaiiBarButtons = section(2, toolbarEnd),
            statusAreaButtons = section(toolbarEnd + 1, menuEnd),
            availableButtons = section(menuEnd + 1, size)
        )
    }
}
