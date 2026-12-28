/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core.data

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.common.clearurls.ClearUrlsRuleFilter
import org.fcitx.fcitx5.android.core.data.DataManager.dataDir
import org.fcitx.fcitx5.android.data.clipboard.HostClipboardFilter
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.FileUtil
import org.fcitx.fcitx5.android.utils.appContext
import org.xmlpull.v1.XmlPullParser
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Build up a Filesystem hierarchy at [dataDir]
 *
 * Operations are synchronized
 */
object DataManager {

    data class PluginPackage(
        val packageName: String,
        val versionName: String,
        val lastUpdateTime: Long,
        val nativeLibraryDir: String
    )

    data class PluginSet(
        private val installed: Set<PluginPackage>,
        val loaded: Set<PluginDescriptor>,
        val failed: Map<String, PluginLoadFailed>
    ) {
        // A plugin can stay installed but fail to merge its data on every sync.
        fun needsReload(detected: Set<PluginPackage>) = installed != detected
    }

    const val PLUGIN_INTENT = "${BuildConfig.APPLICATION_ID}.plugin.MANIFEST"

    private val lock = ReentrantLock()

    private val json by lazy { Json { prettyPrint = true } }

    private val syncedPlugins = MutableStateFlow<PluginSet?>(null)
    val pluginState = syncedPlugins.asStateFlow()

    // should be consistent with the deserialization in DataDescriptorPlugin (:build-logic)
    private fun deserializeDataDescriptor(raw: String): DataDescriptor {
        return json.decodeFromString<DataDescriptor>(raw)
    }

    private fun serializeDataDescriptor(descriptor: DataDescriptor): String {
        return json.encodeToString(descriptor)
    }

    // If Android version supports direct boot, we put the hierarchy in device encrypted storage
    // instead of credential encrypted storage so that data can be accessed before user unlock
    val dataDir: File = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        Timber.d("Using device protected storage")
        appContext.createDeviceProtectedStorageContext().dataDir
    } else {
        File(appContext.applicationInfo.dataDir)
    }

    private fun AssetManager.getDataDescriptor(): DataDescriptor {
        return open(BuildConfig.DATA_DESCRIPTOR_NAME)
            .bufferedReader()
            .use { it.readText() }
            .let { deserializeDataDescriptor(it) }
    }

    fun getLoadedPlugins(): Set<PluginDescriptor> = pluginState.value?.loaded.orEmpty()

    internal fun pluginActivities(packageName: String? = null): List<ComponentName> {
        val pm = appContext.packageManager
        val actions = setOf(
            PLUGIN_INTENT,
            BuildConfig.ORIGINAL_PLUGIN_MANIFEST_ACTION,
            BuildConfig.ORIGINAL_DEBUG_PLUGIN_MANIFEST_ACTION
        )
        return actions.flatMap { action ->
            val intent = Intent(action).setPackage(packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
            } else {
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            }
        }.map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }.distinct()
    }

    fun detectPlugins(): Set<PluginPackage> {
        val pm = appContext.packageManager
        val pluginPackages = pluginActivities().mapTo(linkedSetOf()) { it.packageName }
        val filteredPluginPackages = pluginPackages.filterTo(linkedSetOf(), ::isPluginAllowed)

        val rejectedPackages = pluginPackages - filteredPluginPackages
        if (rejectedPackages.isNotEmpty()) {
            Timber.d("Rejected plugin packages by compatibility policy: ${rejectedPackages.joinToString()}")
        }
        Timber.d("Detected plugin packages: ${filteredPluginPackages.joinToString()}")

        return filteredPluginPackages.mapNotNullTo(linkedSetOf()) { packageName ->
            try {
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    pm.getPackageInfo(packageName, 0)
                }
                PluginPackage(
                    packageName, info.versionName.orEmpty(), info.lastUpdateTime,
                    info.applicationInfo?.nativeLibraryDir.orEmpty()
                )
            } catch (_: PackageManager.NameNotFoundException) {
                // Removed between queryIntentActivities and getPackageInfo.
                null
            }
        }
    }

    private fun parsePluginDescriptors(
        installed: Set<PluginPackage>,
        failedPlugins: MutableMap<String, PluginLoadFailed>
    ): Set<PluginDescriptor> {
        val toLoad = mutableSetOf<PluginDescriptor>()
        for (pkg in installed) {
            val packageName = pkg.packageName
            val res = try {
                appContext.packageManager.getResourcesForApplication(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                failedPlugins[packageName] = PluginLoadFailed.MissingPluginDescriptor
                continue
            }

            @SuppressLint("DiscouragedApi")
            val resId = res.getIdentifier("plugin", "xml", packageName)
            if (resId == 0) {
                Timber.w("Failed to get the plugin descriptor of $packageName")
                failedPlugins[packageName] = PluginLoadFailed.MissingPluginDescriptor
                continue
            }
            val fields = try {
                res.getXml(resId).use { parser ->
                    buildMap<String, String> {
                        while (parser.next() != XmlPullParser.END_DOCUMENT) {
                            if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2) {
                                val tag = parser.name
                                when (tag) {
                                    "apiVersion", "description", "domain", "hasService" ->
                                        put(tag, parser.nextText().trim())
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.w("Cannot parse plugin descriptor of $packageName (%s)", e.javaClass.simpleName)
                failedPlugins[packageName] = PluginLoadFailed.PluginDescriptorParseError
                continue
            }
            val apiVersion = fields["apiVersion"]
            val description = fields["description"]?.let { raw ->
                PluginDescriptor.resolveDescription(raw, packageName) { key ->
                    @SuppressLint("DiscouragedApi")
                    val id = res.getIdentifier(key, "string", packageName)
                    try {
                        if (id == 0) null else res.getString(id)
                    } catch (_: Resources.NotFoundException) {
                        null
                    }
                }
            }

            if (apiVersion != null && description != null) {
                if (PluginDescriptor.pluginAPI == apiVersion) {
                    toLoad.add(
                        PluginDescriptor(
                            packageName,
                            apiVersion,
                            fields["domain"],
                            description,
                            fields["hasService"].toBoolean(),
                            pkg.versionName,
                            pkg.nativeLibraryDir
                        )
                    )
                } else {
                    Timber.w("$packageName's api version [$apiVersion] doesn't match with the current [${PluginDescriptor.pluginAPI}]")
                    failedPlugins[packageName] = PluginLoadFailed.PluginAPIIncompatible(apiVersion)
                }
            } else {
                Timber.w("Failed to parse plugin descriptor of $packageName")
                failedPlugins[packageName] = PluginLoadFailed.PluginDescriptorParseError
            }
        }
        return toLoad
    }

    internal fun isPluginAllowed(packageName: String): Boolean {
        val prefs = AppPrefs.getInstance().advanced
        return PluginPolicy.allows(
            packageName, hasSameSignature(packageName),
            prefs.allowOriginalPlugins.getValue(), prefs.allowedPluginPrefixes.getValue()
        )
    }

    fun hasSameSignature(packageName: String): Boolean {
        val pm = appContext.packageManager
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                pm.checkSignatures(appContext.packageName, packageName) == PackageManager.SIGNATURE_MATCH
            } else {
                fun signers(pkg: String) =
                    pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
                val own = signers(appContext.packageName) ?: return false
                own.isNotEmpty() && own.contentEquals(signers(packageName))
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to compare package signatures")
            false
        }
    }

    fun sync() = lock.withLock {
        val loadedPlugins = mutableSetOf<PluginDescriptor>()
        val failedPlugins = mutableMapOf<String, PluginLoadFailed>()

        val destDescriptorFile = File(dataDir, BuildConfig.DATA_DESCRIPTOR_NAME)

        // load last run's data descriptor
        val oldDescriptor = destDescriptorFile
            .runCatching { deserializeDataDescriptor(bufferedReader().use { it.readText() }) }
            .getOrElse { DataDescriptor("", emptyMap(), emptyMap()) }

        // load app's data descriptor
        val mainDescriptor = appContext.assets.getDataDescriptor()

        val installed = detectPlugins()
        val parsedDescriptors = parsePluginDescriptors(installed, failedPlugins)

        Timber.d("Plugins to load: $parsedDescriptors")

        // Create an empty hierarchy
        val newHierarchy = DataHierarchy()
        // Always add app's first
        newHierarchy.install(mainDescriptor, FileSource.Main)

        val pluginAssets = mutableMapOf<String, AssetManager>()
        var clipboardRules: ClearUrlsRuleFilter? = null

        // Add plugin's one by one
        for (plugin in parsedDescriptors) {
            val assets = try {
                appContext.createPackageContext(plugin.packageName, 0).assets
            } catch (_: PackageManager.NameNotFoundException) {
                failedPlugins[plugin.packageName] = PluginLoadFailed.MissingDataDescriptor(plugin)
                continue
            }
            val descriptor = runCatching { assets.getDataDescriptor() }.onFailure {
                failedPlugins[plugin.packageName] = if (it is FileNotFoundException) {
                    PluginLoadFailed.MissingDataDescriptor(plugin)
                } else {
                    PluginLoadFailed.DataDescriptorParseError(plugin)
                }
                Timber.w("Failed to get or decode data descriptor of '${plugin.name}'")
                Timber.w(it)
            }.getOrNull() ?: continue
            val rules = if (HostClipboardFilter.owns(plugin.packageName)) {
                try {
                    ClearUrlsRuleFilter.fromAssets(assets)
                } catch (e: Exception) {
                    failedPlugins[plugin.packageName] = PluginLoadFailed.InvalidClipboardRules
                    Timber.w("Cannot load clipboard rules (%s)", e.javaClass.simpleName)
                    continue
                }
            } else null
            try {
                newHierarchy.install(descriptor, FileSource.Plugin(plugin))
            } catch (e: DataHierarchy.PathConflict) {
                Timber.w("Path '${e.path}' has already been created by '${e.src}', cannot create file")
                failedPlugins[plugin.packageName] =
                    PluginLoadFailed.PathConflict(plugin, e.path, e.src)
                continue
            } catch (e: DataHierarchy.SymlinkConflict) {
                Timber.w("Path '${e.path}' has already been created by '${e.src}', cannot create symlink")
                failedPlugins[plugin.packageName] =
                    PluginLoadFailed.PathConflict(plugin, e.path, e.src)
                continue
            }
            if (rules != null && (clipboardRules == null || plugin.packageName.endsWith(".debug") == BuildConfig.DEBUG)) {
                clipboardRules = rules
            }
            pluginAssets[plugin.packageName] = assets
            loadedPlugins.add(plugin)
            Timber.d("Merged data hierarchy of ${plugin.name}")
        }

        Timber.d("Hierarchy created")

        // Compute the difference of the created one and the old one
        // Run actions to migrate to the new hierarchy
        DataHierarchy.diff(oldDescriptor, newHierarchy).sortedByDescending { it.ordinal }.forEach {
            Timber.d("Action: $it")
            when (it) {
                is FileAction.CreateFile -> {
                    val assets = if (it.src is FileSource.Plugin)
                        pluginAssets.getValue(it.src.descriptor.packageName)
                    else appContext.assets
                    assets.copyFile(it.path)
                }
                is FileAction.DeleteDir -> {
                    removePath(it.path).getOrThrow()
                }
                is FileAction.DeleteFile -> {
                    removePath(it.path).getOrThrow()
                }
                is FileAction.UpdateFile -> {
                    val assets = if (it.src is FileSource.Plugin)
                        pluginAssets.getValue(it.src.descriptor.packageName)
                    else appContext.assets
                    assets.copyFile(it.path)
                }
                is FileAction.CreateSymlink -> {
                    removePath(it.path).getOrThrow()
                    symlink(it.src, it.path).getOrThrow()
                }
            }
        }
        // save the new hierarchy as the data descriptor to be used in the next run
        destDescriptorFile.bufferedWriter().use {
            it.write(serializeDataDescriptor(newHierarchy.downToDataDescriptor()))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // remove old assets from credential encrypted storage
            val oldDataDir = appContext.dataDir
            val oldDataDescriptor = oldDataDir.resolve(BuildConfig.DATA_DESCRIPTOR_NAME)
            if (oldDataDescriptor.exists()) {
                oldDataDescriptor.delete()
                oldDataDir.resolve("README.md").delete()
                oldDataDir.resolve("usr").deleteRecursively()
            }
        }
        HostClipboardFilter.replace(clipboardRules)
        syncedPlugins.value = PluginSet(installed, loadedPlugins, failedPlugins)
        Timber.d("Synced")
    }

    private fun removePath(path: String) =
        FileUtil.removeFile(dataDir.resolve(path))

    private fun symlink(source: String, target: String) =
        FileUtil.symlink(dataDir.resolve(source), dataDir.resolve(target))

    private fun AssetManager.copyFile(filename: String) {
        open(filename).use { i ->
            File(dataDir, filename)
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { o -> i.copyTo(o) }
        }
    }

    fun deleteAndSync() {
        lock.withLock {
            dataDir.resolve(BuildConfig.DATA_DESCRIPTOR_NAME).delete()
            dataDir.resolve("README.md").delete()
            dataDir.resolve("usr").deleteRecursively()
        }
        sync()
    }

}
