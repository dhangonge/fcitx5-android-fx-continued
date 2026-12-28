/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.graphics.Typeface
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import kotlinx.serialization.encodeToString
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.input.config.ButtonIconFile
import org.fcitx.fcitx5.android.input.config.ButtonLayoutEditor
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.ConfigurableButton
import org.fcitx.fcitx5.android.input.keyboard.KeyRef
import org.fcitx.fcitx5.android.input.keyboard.MacroStep
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.MacroEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsColor
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsDialogBuilder
import org.fcitx.fcitx5.android.utils.AtomicFileCommit
import org.fcitx.fcitx5.android.utils.serializable
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.imageDrawable

internal class ButtonsEditorViewModel : ViewModel() {
    var saved = ButtonLayoutEditor.load()
    val grid = ButtonGrid(saved)
    val importedIcons = mutableSetOf<String>()
}

class ButtonsCustomizerActivity : AppCompatActivity() {

    private val toolbar by lazy {
        MaterialToolbar(this).apply {
            backgroundColor = settingsColor(com.google.android.material.R.attr.colorSurface)
            elevation = 0f
        }
    }

    private val scrollView by lazy {
        androidx.core.widget.NestedScrollView(this).apply {
            isFillViewport = true
            isNestedScrollingEnabled = true
        }
    }

    private val mainContainer by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
        }
    }

    private val recyclerView by lazy {
        RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@ButtonsCustomizerActivity, 4)
            layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent)
            isNestedScrollingEnabled = false
            itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator().apply {
                supportsChangeAnimations = false
            }
        }
    }

    private val ui by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                toolbar,
                LinearLayout.LayoutParams(matchParent, wrapContent)
            )
            addView(
                scrollView,
                LinearLayout.LayoutParams(matchParent, matchParent)
            )
        }
    }

    private val editor by lazy { ViewModelProvider(this)[ButtonsEditorViewModel::class.java] }
    private val grid get() = editor.grid
    private val builtInButtonIds = ButtonLayoutEditor.builtInIds
    private var saveMenuItem: MenuItem? = null
    private val adapter = CombinedAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsTheme.applyDynamicColors(this)
        enableEdgeToEdge()
        setContentView(ui)
        bindSettingsToolbar(toolbar, scrollView)
        supportActionBar?.setTitle(R.string.edit_buttons)

        buildUi()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        saveMenuItem = menu.add(Menu.NONE, MENU_SAVE_ID, Menu.NONE, getString(R.string.save))
        saveMenuItem?.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        updateSaveButtonState()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            finish()
            true
        }
        MENU_SAVE_ID -> {
            saveConfig()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private fun buildUi() {
        mainContainer.removeAllViews()

        // Add hint at the top
        val usageHint = TextView(this).apply {
            text = getString(R.string.buttons_customizer_hint)
            textSize = 12f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            setPadding(0, 0, 0, dp(8))
        }
        mainContainer.addView(usageHint)

        recyclerView.adapter = adapter
        recyclerView.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(
                outRect: android.graphics.Rect, view: View, parent: RecyclerView, state: RecyclerView.State
            ) {
                val gap = dp(4)
                outRect.set(gap, gap, gap, gap)
            }
        })

        mainContainer.addView(recyclerView)
        scrollView.addView(
            mainContainer,
            android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = android.view.Gravity.TOP
            }
        )

        setupDragAndDrop()
    }

    private fun setupDragAndDrop() {
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
            0
        ) {
            override fun getDragDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
                if (!grid.canDrag(viewHolder.bindingAdapterPosition)) return 0
                return super.getDragDirs(recyclerView, viewHolder)
            }

            override fun canDropOver(
                recyclerView: RecyclerView,
                current: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ) = target.bindingAdapterPosition >= 2

            override fun chooseDropTarget(
                selected: RecyclerView.ViewHolder,
                dropTargets: MutableList<RecyclerView.ViewHolder>,
                curX: Int,
                curY: Int
            ): RecyclerView.ViewHolder? {
                // ItemTouchHelper normally waits for the dragged edge to pass the entire target.
                val x = curX + selected.itemView.width / 2
                val y = curY + selected.itemView.height / 2
                return dropTargets.firstOrNull {
                    val cell = it.itemView
                    x in cell.left until cell.right && y in cell.top until cell.bottom
                }
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ) = moveButton(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                // Not used
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    // Give immediate pickup feedback so drag start feels deliberate.
                    viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    viewHolder.itemView.animate().cancel()
                    viewHolder.itemView.alpha = 0.92f
                    viewHolder.itemView.animate()
                        .scaleX(0.96f)
                        .scaleY(0.96f)
                        .translationZ(dp(8f))
                        .setDuration(120L)
                        .start()
                    viewHolder.itemView.setBackgroundColor(
                        this@ButtonsCustomizerActivity.settingsColor(android.R.attr.colorControlHighlight)
                    )
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                // Restore original appearance with a short settle animation.
                viewHolder.itemView.animate().cancel()
                viewHolder.itemView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationZ(0f)
                    .setDuration(120L)
                    .start()
                viewHolder.itemView.alpha = 1.0f
                viewHolder.itemView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }

            // Enable long press to start drag
            override fun isLongPressDragEnabled(): Boolean {
                return true
            }

            override fun getMoveThreshold(viewHolder: RecyclerView.ViewHolder): Float {
                return 0.18f
            }

            override fun getBoundingBoxMargin(): Int {
                return dp(12)
            }
        }).apply {
            attachToRecyclerView(recyclerView)
        }
    }

    private fun moveButton(from: Int, to: Int): Boolean {
        if (!grid.move(from, to)) return false
        adapter.notifyItemMoved(from, to)
        updateSaveButtonState()
        return true
    }

    private fun label(button: ConfigurableButton): String = when (button.id) {
        "toolbar_toggle" -> getString(R.string.expand_toolbar)
        "hide_keyboard" -> getString(R.string.hide_keyboard)
        else -> button.label ?: ButtonAction.fromId(button.id)?.let { getString(it.defaultLabelRes) } ?: button.id
    }

    private fun addLabel(add: ButtonGrid.Add) = getString(
        if (add == ButtonGrid.Add.Toolbar) R.string.kawaii_bar_section else R.string.status_area_section
    )

    private fun chooseSection(position: Int, button: ConfigurableButton) {
        val sections = ButtonGrid.Add.entries
        settingsDialogBuilder()
            .setTitle(label(button))
            .setItems(sections.map(::addLabel).toTypedArray()) { _, which ->
                moveButton(position, grid.indexOf(sections[which]))
            }
            .setNeutralButton(R.string.edit_button_title) { _, _ -> openButtonEditor(button, position) }
            .show()
    }

    private fun showAddMenu(anchor: View, add: ButtonGrid.Add) {
        val popup = android.widget.PopupMenu(this, anchor)
        for (index in grid.availableStart until grid.size) {
            val button = grid.buttonAt(index) ?: continue
            popup.menu.add(label(button)).setOnMenuItemClickListener {
                moveButton(index, grid.indexOf(add))
            }
        }
        popup.menu.add(R.string.edit_button_new_custom).setOnMenuItemClickListener {
            val ids = grid.ids
            val id = generateSequence(1) { it + 1 }.map { "custom_$it" }.first { it !in ids }
            val button = ConfigurableButton(id, macroSteps = listOf(MacroStep.Text("")))
            openButtonEditor(button, grid.indexOf(add))
            true
        }
        popup.show()
    }

    // Macro editor launcher

    private val macroJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var pendingMacroCallback: ((List<MacroStep>?) -> Unit)? = null
    private val macroEditorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val json = result.data?.getStringExtra(MacroEditorActivity.EXTRA_MACRO_RESULT_JSON)
            val steps = if (json != null) {
                try { macroJson.decodeFromString<List<MacroStep>>(json) } catch (_: Exception) { null }
            } else null
            pendingMacroCallback?.invoke(steps ?: MacroEditorActivity.fromStepsExtra(
                result.data?.serializable<ArrayList<Map<*, *>>>(MacroEditorActivity.EXTRA_MACRO_RESULT)
            ))
        }
    }

    // File picker for custom icon
    private var pendingIconCallback: ((String?) -> Unit)? = null
    private val iconPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                // Get the original filename from the content provider
                var fileName = "icon"
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) {
                            fileName = cursor.getString(nameIdx)?.substringAfterLast('/')
                                ?.takeUnless { it.isBlank() || it == "." || it == ".." } ?: fileName
                        }
                    }
                }
                val extDir = requireNotNull(getExternalFilesDir(null))
                val iconDir = File(extDir, ButtonIconFile.DIR)
                iconDir.mkdirs()
                // Avoid overwriting existing files with same name
                var destFile = File(iconDir, fileName)
                var counter = 1
                while (destFile.exists()) {
                    val dotIdx = fileName.lastIndexOf('.')
                    val baseName = if (dotIdx >= 0) fileName.substring(0, dotIdx) else fileName
                    val ext = if (dotIdx >= 0) fileName.substring(dotIdx) else ""
                    destFile = File(iconDir, "${baseName}_$counter$ext")
                    counter++
                }
                requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                    AtomicFileCommit.write(destFile) { output -> input.copyTo(output) }
                }
                editor.importedIcons.add(destFile.name)
                // Store a portable relative path so the config survives export/import
                // across build variants with different applicationIds.
                pendingIconCallback?.invoke("${ButtonIconFile.PREFIX}${ButtonIconFile.DIR}/${destFile.name}")
            } catch (_: Exception) {
                pendingIconCallback?.invoke(null)
            }
        } else {
            pendingIconCallback?.invoke(null)
        }
    }

    private fun openMacroEditor(steps: List<MacroStep>?, callback: (List<MacroStep>?) -> Unit) {
        pendingMacroCallback = callback
        val intent = android.content.Intent(this, MacroEditorActivity::class.java).apply {
            val stepsList = steps ?: emptyList()
            putExtra(MacroEditorActivity.EXTRA_MACRO_STEPS_JSON, macroJson.encodeToString(stepsList))
            // Also include Map format for backward compatibility
            putExtra(MacroEditorActivity.EXTRA_MACRO_STEPS, MacroEditorActivity.toStepsExtra(stepsList))
            putExtra(MacroEditorActivity.EXTRA_EVENT_TYPE, getString(R.string.edit_button_macro_event_type))
            putStringArrayListExtra(MacroEditorActivity.EXTRA_LAYOUT_TARGETS, ArrayList(availableLayoutTargets()))
        }
        macroEditorLauncher.launch(intent)
    }

    private fun availableLayoutTargets(): List<String> = runCatching {
        val dataManager = LayoutDataManager(this)
        dataManager.loadFromFile(ConfigProviders.provider.textKeyboardLayoutFile())
        val entryKeys = dataManager.entries.keys.toList()
        val layerAliases = entryKeys.mapNotNull { key ->
            val subMode = key.substringAfter(':', "")
            if (subMode.isNotEmpty() && LayoutJsonUtils.isLayerSubModeLabel(subMode)) {
                LayoutJsonUtils.childNameFromLayerLabel(subMode)
            } else {
                null
            }
        }
        (layerAliases + entryKeys).distinct().sortedWith(
            compareBy<String> { if (it.contains(':')) 1 else 0 }.thenBy { it }
        )
    }.getOrDefault(emptyList())

    private fun labeledInput(label: String, hint: String, value: String?, parent: LinearLayout): EditText {
        val row = TextInputLayout(parent.context).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            this.hint = label
            helperText = hint
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val editText = TextInputEditText(row.context).apply {
            setText(value ?: "")
            setTextColor(settingsColor(android.R.attr.textColorPrimary))
            setHintTextColor(settingsColor(android.R.attr.textColorSecondary))
        }
        row.addView(editText)
        parent.addView(row)
        return editText
    }

    private fun openButtonEditor(button: ConfigurableButton, position: Int) {
        val isBuiltIn = button.id in builtInButtonIds
        val isNew = grid[position] is ButtonGrid.Add

        val dialogView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        // Macro steps data
        var currentSteps = button.macroSteps
        lateinit var stepsSummaryText: TextView
        fun stepsSummary(): String {
            val s = currentSteps ?: return "(none)"
            if (s.isEmpty()) return "(none)"
            return s.joinToString(" → ") { step ->
                when (step) {
                    is MacroStep.Tap -> "Tap ${step.keys.joinToString { (it as? KeyRef.Fcitx)?.code ?: it.toString() }}"
                    is MacroStep.Text -> "Text: ${step.text.take(12)}"
                    is MacroStep.AppAction -> "App: ${step.id}"
                    is MacroStep.Shortcut -> "Shortcut: ${step.key}"
                    is MacroStep.Edit -> "Edit: ${step.action}"
                    is MacroStep.Down -> "Down: ${step.keys.size} key(s)"
                    is MacroStep.Up -> "Up: ${step.keys.size} key(s)"
                    is MacroStep.LayerSwitch -> "Layer: ${step.mode}→${step.target}"
                }
            }
        }

        // ID input (only for non-built-in)
        var idInput: EditText? = null
        if (!isBuiltIn) {
            idInput = labeledInput(getString(R.string.edit_button_label_id), getString(R.string.edit_button_hint_id), button.id, dialogView)
        }

        // Text icon input
        val textInput = labeledInput(getString(R.string.edit_button_label_text), getString(R.string.edit_button_hint_text), button.text, dialogView)

        // Custom label input (only for non-built-in)
        var labelInput: EditText? = null
        if (!isBuiltIn) {
            labelInput = labeledInput(getString(R.string.edit_button_label_label), getString(R.string.custom_label_hint), button.label, dialogView)
        }

        // File icon picker
        var iconPath = button.icon
        lateinit var iconPathText: TextView
        val iconBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val pickIconBtn = MaterialButton(this).apply {
            text = getString(R.string.edit_button_pick_icon)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, wrapContent).apply { weight = 1f; topMargin = dp(4) }
            setOnClickListener {
                pendingIconCallback = { path ->
                    if (path != null) {
                        iconPath = path
                        iconPathText.text = path.removePrefix("file:").takeLast(30)
                    }
                }
                iconPickerLauncher.launch(arrayOf("image/png", "image/webp", "image/svg+xml", "text/xml", "application/xml"))
            }
        }
        val clearIconBtn = MaterialButton(this).apply {
            text = "✕"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(wrapContent, wrapContent).apply { marginStart = dp(4); topMargin = dp(4) }
            setOnClickListener {
                iconPath = null
                iconPathText.text = getString(R.string.edit_button_no_custom_icon)
            }
        }
        iconBtnRow.addView(pickIconBtn)
        iconBtnRow.addView(clearIconBtn)
        dialogView.addView(iconBtnRow)
        iconPathText = TextView(this).apply {
            text = if (button.icon != null && button.icon.startsWith("file:"))
                button.icon.removePrefix("file:").takeLast(30) else getString(R.string.edit_button_no_custom_icon)
            textSize = 11f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            setPadding(dp(8), dp(2), 0, 0)
        }
        dialogView.addView(iconPathText)

        // Edit Macro Steps button
        if (!isBuiltIn) {
            val macroBtn = MaterialButton(this).apply {
                text = getString(R.string.edit_button_macro)
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent).apply { topMargin = dp(4) }
                setOnClickListener {
                    openMacroEditor(currentSteps) { newSteps ->
                        if (newSteps != null) {
                            currentSteps = newSteps.ifEmpty { null }
                            stepsSummaryText.text = stepsSummary()
                        }
                    }
                }
            }
            dialogView.addView(macroBtn)
        }

        // Macro steps summary
        if (!isBuiltIn) {
            stepsSummaryText = TextView(this).apply {
                text = stepsSummary()
                textSize = 11f
                setTextColor(settingsColor(android.R.attr.textColorSecondary))
                setPadding(dp(8), dp(4), 0, 0)
            }
            dialogView.addView(stepsSummaryText)
        }

        settingsDialogBuilder()
            .setTitle("${getString(R.string.edit_button_title)} ${button.id}")
            .setView(android.widget.ScrollView(this).apply { addView(dialogView) })
            .apply {
                if (!isBuiltIn && !isNew) {
                    setNeutralButton(R.string.delete) { dialog, _ ->
                        this@ButtonsCustomizerActivity.settingsDialogBuilder()
                            .setTitle(R.string.delete_button_title)
                            .setMessage(R.string.delete_button_confirm)
                            .setPositiveButton(R.string.delete) { _, _ ->
                                grid.remove(position)
                                adapter.notifyItemRemoved(position)
                                updateSaveButtonState()
                                dialog.dismiss()
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    }
                }
            }
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .show().also { dialog ->
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val newId = idInput?.text?.toString()?.trim() ?: button.id
                    val error = when {
                        newId.isEmpty() -> R.string.edit_button_id_empty
                        newId != button.id && newId in builtInButtonIds -> R.string.edit_button_id_reserved
                        newId != button.id && newId in grid.ids -> R.string.edit_button_id_duplicate
                        else -> null
                    }
                    if (error != null) {
                        idInput?.error = getString(error)
                        return@setOnClickListener
                    }
                    grid.edit(position, button.copy(
                        id = newId,
                        icon = iconPath,
                        label = if (isBuiltIn) button.label else labelInput?.text?.toString()?.trim()?.ifEmpty { null },
                        text = textInput.text?.toString()?.trim()?.ifEmpty { null },
                        macroSteps = currentSteps
                    ))
                    if (isNew) adapter.notifyItemInserted(position) else adapter.notifyItemChanged(position)
                    updateSaveButtonState()
                    dialog.dismiss()
                }
            }
    }

    private fun saveConfig() {
        val config = grid.snapshot()
        try {
            ButtonLayoutEditor.save(config)
        } catch (e: Exception) {
            Toast.makeText(this, "${getString(R.string.save_failed)}: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }
        val removed = (ButtonLayoutEditor.iconFiles(editor.saved) + editor.importedIcons) -
            ButtonLayoutEditor.iconFiles(config)
        editor.saved = config
        editor.importedIcons.clear()
        updateSaveButtonState()
        val dir = getExternalFilesDir(null)?.let { File(it, ButtonIconFile.DIR) } ?: return
        removed.forEach { name -> runCatching { File(dir, name).takeIf { it.isFile }?.delete() } }
    }

    private fun updateSaveButtonState() {
        saveMenuItem?.isEnabled = grid.snapshot() != editor.saved
    }

    private inner class CombinedAdapter : RecyclerView.Adapter<ButtonViewHolder>() {
        override fun getItemCount() = grid.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            ButtonViewHolder(ButtonEntryUi(parent.context))

        override fun onBindViewHolder(holder: ButtonViewHolder, position: Int) {
            val ui = holder.ui
            val item = grid[position]
            if (item is ButtonGrid.Add) {
                ui.setButton(addLabel(item), 0, "+", add = true)
            } else {
                val button = requireNotNull(grid.buttonAt(position))
                val icon = button.icon
                val text = button.text?.takeIf { it.isNotEmpty() }
                val fileIcon = text == null && ButtonIconFile.isFileIcon(icon)
                val drawable = if (fileIcon) ButtonIconFile.loadDrawable(requireNotNull(icon)) else null
                val defaultIcon = when (button.id) {
                    "toolbar_toggle" -> R.drawable.ic_baseline_expand_more_24
                    "hide_keyboard" -> R.drawable.ic_baseline_arrow_drop_down_24
                    else -> ButtonAction.fromId(button.id)?.defaultIcon ?: 0
                }
                val res = when {
                    text != null -> 0
                    icon == null || fileIcon -> defaultIcon
                    else -> resources.getIdentifier(icon, "drawable", packageName).takeIf { it != 0 } ?: defaultIcon
                }
                ui.setButton(label(button), res, text, drawable, ButtonIconFile.shouldTintIcon(icon))
            }
            ui.root.setOnClickListener {
                // notifyItemMoved does not rebind the views whose positions changed.
                val index = holder.bindingAdapterPosition
                when (val current = grid[index]) {
                    is ButtonGrid.Add -> showAddMenu(it, current)
                    is ButtonGrid.Button -> if (index >= grid.availableStart) {
                        chooseSection(index, current.value)
                    } else {
                        openButtonEditor(current.value, index)
                    }
                    null -> Unit
                }
            }
        }
    }

    private class ButtonViewHolder(val ui: ButtonEntryUi) : RecyclerView.ViewHolder(ui.root)
}

private class ButtonEntryUi(override val ctx: android.content.Context) : Ui {
    private var label = ""
    private var iconRes = 0
    private var circleText: String? = null
    private var customDrawable: android.graphics.drawable.Drawable? = null
    private var tintCustomDrawable = true

    private val bkgDrawable = ShapeDrawable(OvalShape())

    val bkg = frameLayout {
        background = bkgDrawable
        layoutParams = android.view.ViewGroup.LayoutParams(ctx.dp(48), ctx.dp(48))
    }

    val icon = imageView {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    val textIcon = view(::AutoScaleTextView) {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20f)
        gravity = android.view.Gravity.CENTER
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            typeface = Typeface.create(typeface, 600, false)
        } else {
            setTypeface(typeface, Typeface.BOLD)
        }
    }

    val labelView = textView {
        textSize = 12f
        gravity = gravityCenter
        setTextColor(ctx.settingsColor(android.R.attr.textColorPrimary))
        text = label
        visibility = if (label.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
    }

    override val root: android.view.View = run {
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            layoutParams = android.view.ViewGroup.LayoutParams(matchParent, matchParent)

            addView(bkg)
            addView(labelView, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dp(6)
            })
        }

        android.widget.FrameLayout(ctx).apply {
            addView(content, android.view.ViewGroup.LayoutParams(matchParent, matchParent))
            layoutParams = RecyclerView.LayoutParams(matchParent, ctx.dp(88))
        }
    }

    init {
        updateColors()
        updateIcon()
    }

    fun setButton(
        newLabel: String,
        newIconRes: Int,
        newCircleText: String? = null,
        newDrawable: android.graphics.drawable.Drawable? = null,
        shouldTintCustomDrawable: Boolean = true,
        add: Boolean = false
    ) {
        label = newLabel
        iconRes = newIconRes
        circleText = newCircleText
        customDrawable = newDrawable
        tintCustomDrawable = shouldTintCustomDrawable
        labelView.text = label
        labelView.visibility = if (label.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        updateColors(add)
        updateIcon()
    }

    private fun updateColors(add: Boolean = false) {
        val contentColor = ctx.settingsColor(android.R.attr.textColorPrimary)
        val bgColor = ctx.settingsColor(
            if (add) com.google.android.material.R.attr.colorPrimaryContainer
            else com.google.android.material.R.attr.colorSurfaceContainerHigh
        )

        bkgDrawable.paint.color = bgColor
        bkgDrawable.invalidateSelf()
        labelView.setTextColor(contentColor)
        textIcon.setTextColor(contentColor)
    }

    private fun updateIcon() {
        bkg.removeAllViews()
        val contentColor = ctx.settingsColor(android.R.attr.textColorPrimary)

        if (customDrawable != null) {
            icon.visibility = android.view.View.VISIBLE
            textIcon.visibility = android.view.View.GONE
            icon.setImageDrawable(customDrawable?.mutate())
            if (tintCustomDrawable) {
                icon.imageDrawable?.setTint(contentColor)
            } else {
                icon.imageDrawable?.setTintList(null)
            }
            bkg.addView(icon, android.widget.FrameLayout.LayoutParams(ctx.dp(32), ctx.dp(32)).apply {
                gravity = android.view.Gravity.CENTER
            })
        } else if (iconRes != 0) {
            icon.visibility = android.view.View.VISIBLE
            textIcon.visibility = android.view.View.GONE
            icon.setImageDrawable(ctx.getDrawable(iconRes))
            // Apply tint to icon (similar to StatusAreaEntryUi)
            icon.imageDrawable?.setTint(contentColor)
            bkg.addView(icon, android.widget.FrameLayout.LayoutParams(ctx.dp(32), ctx.dp(32)).apply {
                gravity = android.view.Gravity.CENTER
            })
        } else {
            icon.visibility = android.view.View.GONE
            textIcon.visibility = android.view.View.VISIBLE
            // Use circleText if provided, otherwise use first character of label
            textIcon.text = circleText ?: label.firstOrNull()?.toString() ?: ""
            textIcon.setTextColor(contentColor)
            bkg.addView(textIcon, android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT).apply {
                gravity = android.view.Gravity.CENTER
            })
        }
    }
}

private const val MENU_SAVE_ID = 3001
