/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.search

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.NavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.search.SearchView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.FragmentSettingsHomeBinding
import org.fcitx.fcitx5.android.ui.main.settings.catalog.SettingsNavigator

class SettingsSearchController(
    private val activity: AppCompatActivity,
    private val binding: FragmentSettingsHomeBinding,
    private val owner: LifecycleOwner,
    private val nav: NavController
) {
    private val index = SettingsSearchIndex.fromCatalog { activity.getString(it) }
    private var pendingEntry: SettingsSearchEntry? = null
    private val results = ResultsAdapter { entry ->
        // Wait for the overlay to close before navigating. Never invoke a row's action.
        if (pendingEntry == null) {
            pendingEntry = entry
            binding.settingsSearchView.hide()
        }
    }
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { binding.settingsSearchView.hide() }
    }

    init {
        binding.settingsSearchView.setupWithSearchBar(binding.settingsSearchBar)
        // Own the priority explicitly; XML disables SearchView's separate back handler.
        activity.onBackPressedDispatcher.addCallback(owner, back)
        binding.settingsSearchView.setStatusBarSpacerEnabled(false)
        binding.settingsSearchView.addTransitionListener { _, _, state ->
            if (state == SearchView.TransitionState.SHOWING) {
                // NavHost callbacks may have started after Activity.onCreate.
                back.remove()
                activity.onBackPressedDispatcher.addCallback(owner, back)
            }
            back.isEnabled = state != SearchView.TransitionState.HIDDEN
            if (state == SearchView.TransitionState.HIDDEN) {
                val entry = pendingEntry
                pendingEntry = null
                if (entry != null && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    SettingsNavigator.open(activity, nav, entry.target, entry.focusKey)
                }
            }
        }
        binding.settingsSearchResults.layoutManager = LinearLayoutManager(activity)
        binding.settingsSearchResults.adapter = results
        binding.settingsSearchView.editText.doAfterTextChanged { query ->
            val matches = index.search(query?.toString().orEmpty())
            results.submit(matches)
            binding.settingsSearchEmpty.isVisible = matches.isEmpty()
            binding.settingsSearchEmpty.setText(if (query.isNullOrBlank()) R.string.settings_search_prompt else R.string.settings_search_empty)
        }
    }

    private class ResultsAdapter(private val open: (SettingsSearchEntry) -> Unit) : RecyclerView.Adapter<ResultsAdapter.Holder>() {
        private var matches = emptyList<SettingsSearchIndex.Match>()
        fun submit(matches: List<SettingsSearchIndex.Match>) {
            this.matches = matches
            notifyDataSetChanged()
        }
        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.search_result_title)
            val path: TextView = view.findViewById(R.id.search_result_path)
            val hint: TextView = view.findViewById(R.id.search_result_hint)
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_settings_search_result, parent, false)
        )
        override fun getItemCount() = matches.size
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val match = matches[position]
            holder.title.text = match.entry.title
            holder.path.text = match.entry.breadcrumb
            holder.hint.isVisible = match.entry.dangerous || match.rank >= 3
            holder.hint.setText(if (match.entry.dangerous) R.string.settings_search_dangerous else R.string.settings_search_matched)
            holder.itemView.setOnClickListener { open(match.entry) }
        }
    }
}
