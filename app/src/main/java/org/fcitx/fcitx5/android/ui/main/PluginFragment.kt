/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.core.data.FileSource
import org.fcitx.fcitx5.android.core.data.PluginLoadFailed
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceVisibilityEvaluator
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.PrefixListDialogFragment
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.addPreference

class PluginFragment : PaddingPreferenceFragment() {

    private val refreshRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val policyListener = ManagedPreferenceProvider.OnChangeListener { key ->
        val advanced = AppPrefs.getInstance().advanced
        if (key == advanced.allowOriginalPlugins.key || key == advanced.allowedPluginPrefixes.key) {
            refreshRequests.tryEmit(Unit)
        }
    }
    private var displayed: DataManager.PluginSet? = null
    private lateinit var reloadPreference: Preference
    private var evaluator: ManagedPreferenceVisibilityEvaluator? = null

    private fun pluginPrefixesSummary() = AppPrefs.getInstance().advanced.allowedPluginPrefixes.getValue().joinToString(", ")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val advanced = AppPrefs.getInstance().advanced
        evaluator = ManagedPreferenceVisibilityEvaluator(advanced) { changes ->
            activity?.runOnUiThread {
                changes.forEach { (key, enabled) -> findPreference<Preference>(key)?.isEnabled = enabled }
            }
        }.also { it.evaluateVisibility() }
        childFragmentManager.setFragmentResultListener(PrefixListDialogFragment.REQUEST_KEY, this) { _, _ ->
            findPreference<Preference>(advanced.allowedPluginPrefixes.key)?.summary = pluginPrefixesSummary()
        }
    }

    override fun onDestroy() {
        evaluator?.destroy()
        evaluator = null
        super.onDestroy()
    }

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshRequests.tryEmit(Unit)
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        DataManager.pluginState.value?.let(::showPlugins)
    }

    private fun showPlugins(plugins: DataManager.PluginSet) {
        if (displayed == plugins) return
        displayed = plugins
        preferenceScreen = createPreferenceScreen(plugins)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(
                    DataManager.pluginState.filterNotNull(),
                    refreshRequests.onStart { emit(Unit) }
                ) { plugins, _ -> plugins }.collectLatest { plugins ->
                    showPlugins(plugins)
                    val detected = withContext(Dispatchers.IO) { DataManager.detectPlugins() }
                    reloadPreference.isVisible = plugins.needsReload(detected)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppPrefs.getInstance().advanced.registerOnChangeListener(policyListener)
        requireContext().registerReceiver(packageChangeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
    }

    override fun onPause() {
        AppPrefs.getInstance().advanced.unregisterOnChangeListener(policyListener)
        requireContext().unregisterReceiver(packageChangeReceiver)
        super.onPause()
    }

    private fun createPreferenceScreen(plugins: DataManager.PluginSet): PreferenceScreen =
        preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.settings_plugin_compatibility) {
                val advanced = AppPrefs.getInstance().advanced
                advanced.managedPreferencesUi.filter {
                    it.key == "allow_original_plugins" || it.key == "allowed_plugin_prefixes"
                }.forEach { ui ->
                    addPreference(ui.createUi(requireContext()).apply {
                        isEnabled = ui.isEnabled()
                        if (key == "allowed_plugin_prefixes") {
                            summary = pluginPrefixesSummary()
                            setOnPreferenceClickListener {
                                PrefixListDialogFragment().show(childFragmentManager, PrefixListDialogFragment.TAG)
                                true
                            }
                        }
                    })
                }
            }
            reloadPreference = addPreference(
                R.string.plugin_needs_reload,
                icon = R.drawable.ic_baseline_info_24,
                onClick = { FcitxDaemon.restartFcitx() }
            ).apply { isVisible = false }
            val loaded = plugins.loaded
            val failed = plugins.failed
            if (loaded.isEmpty() && failed.isEmpty()) {
                // use PreferenceCategory to show a divider below the "reload" preference
                addCategory(R.string.no_plugins) {
                    isIconSpaceReserved = false
                    @SuppressLint("PrivateResource")
                    // we can't hide PreferenceCategory's title,
                    // but we can make it looks like a normal preference
                    layoutResource = androidx.preference.R.layout.preference_material
                }
                return@apply
            }
            if (loaded.isNotEmpty()) {
                addCategory(R.string.plugins_loaded) {
                    isIconSpaceReserved = false
                    loaded.forEach {
                        addPreference(it.name, "${it.versionName}\n${it.description}") {
                            startPluginAboutActivity(it.packageName)
                        }
                    }
                }
            }
            if (failed.isNotEmpty()) {
                addCategory(R.string.plugins_failed) {
                    isIconSpaceReserved = false
                    failed.forEach { (packageName, reason) ->
                        val summary = when (reason) {
                            is PluginLoadFailed.DataDescriptorParseError -> {
                                getString(R.string.invalid_data_descriptor)
                            }
                            is PluginLoadFailed.MissingDataDescriptor -> {
                                getString(R.string.missing_data_descriptor)
                            }
                            PluginLoadFailed.MissingPluginDescriptor -> {
                                getString(R.string.missing_plugin_descriptor)
                            }
                            is PluginLoadFailed.PathConflict -> {
                                val owner = when (reason.existingSrc) {
                                    FileSource.Main -> getString(R.string.main_program)
                                    is FileSource.Plugin -> reason.existingSrc.descriptor.name
                                }
                                getString(R.string.path_conflict, reason.path, owner)
                            }
                            is PluginLoadFailed.PluginAPIIncompatible -> {
                                getString(R.string.incompatible_api, reason.api)
                            }
                            PluginLoadFailed.PluginDescriptorParseError -> {
                                getString(R.string.invalid_plugin_descriptor)
                            }
                        }
                        addPreference(packageName, summary) {
                            startPluginAboutActivity(packageName)
                        }
                    }
                }
            }
        }

    private fun startPluginAboutActivity(pkg: String): Boolean {
        val ctx = requireContext()
        val pm = ctx.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                Intent(DataManager.PLUGIN_INTENT),
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            pm.queryIntentActivities(Intent(DataManager.PLUGIN_INTENT), PackageManager.MATCH_ALL)
        }.firstOrNull {
            it.activityInfo.packageName == pkg
        }?.also {
            ctx.startActivity(Intent().apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                component = ComponentName(it.activityInfo.packageName, it.activityInfo.name)
            })
        } ?: run {
            // fallback to settings app info page if activity not found
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                data = Uri.fromParts("package", pkg, null)
            })
        }
        return true
    }

}
