/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.input.config.ButtonLayoutDraft
import org.fcitx.fcitx5.android.input.config.ButtonLayoutEditor
import org.fcitx.fcitx5.android.input.config.ButtonsLayoutConfig
import org.fcitx.fcitx5.android.input.config.ConfigurableButton
import org.fcitx.fcitx5.android.input.keyboard.MacroStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ButtonGridTest {
    @get:Rule val temp = TemporaryFolder()

    private val keyboard = ConfigurableButton("virtual_keyboard", text = "KB", longPressAction = "hold")
    private val actions = listOf("undo", "virtual_keyboard", "language_switch")
    private val original = ButtonLayoutEditor.prepare(
        ButtonsLayoutConfig(listOf(ConfigurableButton("undo")), listOf(keyboard)), actions
    )

    private fun saveAndReopen(config: ButtonsLayoutConfig): ButtonsLayoutConfig {
        val file = File(temp.root, "config/ButtonsLayout.json")
        ButtonLayoutEditor.save(config, file)
        return ButtonLayoutEditor.prepare(Json.decodeFromString<ButtonsLayoutConfig>(file.readText()), actions)
    }

    @Test
    fun virtualKeyboardCanCrossBothAddButtonsAfterReopening() {
        val grid = ButtonGrid(original)
        assertTrue(grid.move(4, 5))
        val stored = saveAndReopen(grid.snapshot())
        assertTrue(stored.statusAreaButtons.isEmpty())
        assertEquals(keyboard, stored.availableButtons.first())
        val reopened = ButtonGrid(stored)
        assertTrue(reopened.move(reopened.availableStart, reopened.indexOf(ButtonGrid.Add.Toolbar)))
        assertEquals(keyboard, reopened.snapshot().kawaiiBarButtons.last())
        assertTrue(reopened.move(3, 4))
        assertEquals(original, saveAndReopen(reopened.snapshot()))
    }

    @Test
    fun fixedButtonsAndAddControlsCannotBeDraggedOrDisplaced() {
        val grid = ButtonGrid(original)
        for (position in listOf(-1, 0, 1, grid.size)) {
            assertFalse(grid.move(position, 2))
            assertFalse(grid.move(2, position))
        }
        for (add in ButtonGrid.Add.entries) assertFalse(grid.move(grid.indexOf(add), 2))
        assertFalse(grid.move(2, 2))
        assertEquals(original, grid.snapshot())
    }

    @Test
    fun movingEveryButtonAcrossEachBoundaryKeepsIdsAndSectionOrder() {
        for (from in 0 until ButtonGrid(original).size) {
            for (to in 0 until ButtonGrid(original).size) {
                val grid = ButtonGrid(original)
                if (!grid.move(from, to)) continue
                val changed = grid.snapshot()
                assertEquals(original, ButtonGrid(changed).apply { assertTrue(move(to, from)) }.snapshot())
                assertEquals(original.kawaiiBarButtons.size + original.statusAreaButtons.size + original.availableButtons.size,
                    changed.kawaiiBarButtons.size + changed.statusAreaButtons.size + changed.availableButtons.size)
                assertEquals(grid.ids, ButtonGrid(original).ids)
            }
        }
    }

    @Test
    fun hiddenMacroAndItsPortableIconSurviveEditingOtherButtons() {
        val grid = ButtonGrid(original)
        val macro = ConfigurableButton("custom_1", icon = "file:/old/namespace/button_icons/face.png",
            label = "Macro", macroSteps = listOf(MacroStep.Text("ok")))
        grid.edit(grid.indexOf(ButtonGrid.Add.Menu), macro)
        assertTrue(grid.move(5, grid.size - 1))
        grid.edit(2, requireNotNull(grid.buttonAt(2)).copy(text = "U"))
        val restored = saveAndReopen(grid.snapshot())
        assertEquals(macro.copy(icon = "file:button_icons/face.png"), restored.availableButtons.last())
        assertEquals(setOf("face.png"), ButtonLayoutEditor.iconFiles(restored))
        val reopened = ButtonGrid(restored)
        reopened.remove(reopened.size - 1)
        assertTrue(ButtonLayoutEditor.iconFiles(reopened.snapshot()).isEmpty())
    }

    @Test
    fun legacyLayoutAddsMissingActionsOnceAndKeepsUnknownButtons() {
        val legacy = Json.decodeFromString<ButtonsLayoutConfig>("""
            {"kawaiiBarButtons":[{"id":"undo"},{"id":"more"},{"id":"custom"}],
             "statusAreaButtons":[{"id":"undo"},{"id":"input_method_options"},{"id":"hide_keyboard"}]}
        """.trimIndent())
        val prepared = ButtonLayoutEditor.prepare(legacy, actions + actions)
        assertEquals(listOf("undo", "custom"), prepared.kawaiiBarButtons.map { it.id })
        assertTrue(prepared.statusAreaButtons.isEmpty())
        assertEquals(listOf("virtual_keyboard", "language_switch"), prepared.availableButtons.map { it.id })
        assertEquals(prepared, saveAndReopen(prepared))
    }

    @Test
    fun liveToolbarCanMoveToLastGapAndAcrossEquallySizedLists() {
        val source = actions.map { ConfigurableButton(it) }
        assertEquals(2, ButtonLayoutEditor.insertionIndex(source, 0, source, source.size))
        assertEquals(0, ButtonLayoutEditor.insertionIndex(source, 2, source, 0))
        assertNull(ButtonLayoutEditor.insertionIndex(source, 0, source, 1))
        assertNull(ButtonLayoutEditor.insertionIndex(source, -1, source, 2))
        assertEquals(3, ButtonLayoutEditor.insertionIndex(source, 1, source.toMutableList(), source.size))
        assertEquals(0, ButtonLayoutEditor.insertionIndex(source, 1, emptyList(), 2))
    }

    @Test
    fun cancellingAcrossSectionsRestoresTheLastDropAndKeepsEarlierChanges() {
        val draft = ButtonLayoutDraft(original)
        draft.toolbar.add(draft.menu.removeAt(0))
        draft.drop()
        val saved = draft.confirmed
        assertEquals(keyboard, saved.kawaiiBarButtons.last())
        draft.menu.add(draft.available.removeAt(0))
        draft.toolbar.add(0, draft.menu.removeAt(0))
        assertEquals(saved, draft.confirmed)
        draft.cancel()
        assertEquals(saved.availableButtons, draft.available)
        assertEquals(saved.statusAreaButtons, draft.menu)
        assertEquals(saved.kawaiiBarButtons, draft.toolbar)
        assertEquals(saved, saveAndReopen(draft.confirmed))
    }

    @Test
    fun closingMidDragCannotPersistAReorderPreview() {
        val draft = ButtonLayoutDraft(original)
        draft.available.add(draft.toolbar.removeAt(0))
        assertEquals(original, saveAndReopen(draft.confirmed))
        draft.drop()
        draft.available.reverse()
        draft.cancel()
        assertEquals(listOf("language_switch", "undo"), draft.available.map { it.id })
        assertTrue(draft.toolbar.isEmpty())
    }

    @Test
    fun aFailedSaveDoesNotReplaceOrCleanExistingFiles() {
        val existing = temp.newFile("existing").apply { writeText("unchanged") }
        assertTrue(runCatching { ButtonLayoutEditor.save(original, File(existing, "ButtonsLayout.json")) }.isFailure)
        assertEquals("unchanged", existing.readText())
        assertTrue(runCatching { ButtonLayoutEditor.save(original, null) }.isFailure)
    }
}
