/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.core.database.sqlite.transaction
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.phrases.PhraseStore
import org.fcitx.fcitx5.android.utils.ClipboardMediaCache
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.errorRuntime
import org.fcitx.fcitx5.android.utils.extract
import org.fcitx.fcitx5.android.utils.versionCodeCompat
import org.fcitx.fcitx5.android.utils.withTempDir
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object UserDataManager {

    private val json = Json { prettyPrint = true }

    @Serializable
    data class Metadata(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val exportTime: Long
    )

    // Allow importing user data from any build variant of Fcitx5 Android
    private const val allowedPackageNamePrefix = "org.fcitx.fcitx5.android"

    // Upstream release package name. Always written into exported metadata so that
    // upstream's strict `metadata.packageName == BuildConfig.APPLICATION_ID` check
    // accepts our exports out of the box. The SharedPreferences XML in the zip is
    // renamed to match this name for the same reason.
    private const val canonicalExportPackageName = "org.fcitx.fcitx5.android"

    private fun isAllowedPackageName(packageName: String): Boolean {
        return packageName == allowedPackageNamePrefix || packageName.startsWith("$allowedPackageNamePrefix.")
    }

    private fun writeFileTree(srcDir: File, destPrefix: String, dest: ZipOutputStream) {
        dest.putNextEntry(ZipEntry("$destPrefix/"))
        srcDir.walkTopDown().forEach { f ->
            val related = f.relativeTo(srcDir)
            if (related.path != "") {
                if (f.isDirectory) {
                    dest.putNextEntry(ZipEntry("$destPrefix/${related.path}/"))
                } else if (f.isFile) {
                    dest.putNextEntry(ZipEntry("$destPrefix/${related.path}"))
                    f.inputStream().use { it.copyTo(dest) }
                }
            }
        }
    }

    /**
     * Write shared_prefs into the zip, renaming this build's package-specific
     * preferences XML (`<currentPkg>_preferences.xml`) to the canonical upstream name
     * (`org.fcitx.fcitx5.android_preferences.xml`) so the resulting zip is portable
     * across upstream, fx and mainline builds. Other variants' preferences XML files
     * are skipped (mirrors the importer's behavior).
     */
    private fun writeSharedPrefsTree(srcDir: File, dest: ZipOutputStream) {
        val destPrefix = "shared_prefs"
        val currentPrefsFileName = "${appContext.packageName}_preferences.xml"
        val canonicalPrefsFileName = "${canonicalExportPackageName}_preferences.xml"
        dest.putNextEntry(ZipEntry("$destPrefix/"))
        srcDir.walkTopDown().forEach { f ->
            val related = f.relativeTo(srcDir).path
            if (related.isEmpty()) return@forEach
            if (f.isDirectory) {
                dest.putNextEntry(ZipEntry("$destPrefix/$related/"))
                return@forEach
            }
            if (!f.isFile) return@forEach
            val mappedRelated = when {
                f.name == currentPrefsFileName ->
                    related.substring(0, related.length - f.name.length) + canonicalPrefsFileName
                // Skip other variants' preferences files to avoid confusion on import.
                f.name.endsWith("_preferences.xml") -> return@forEach
                else -> related
            }
            dest.putNextEntry(ZipEntry("$destPrefix/$mappedRelated"))
            f.inputStream().use { it.copyTo(dest) }
        }
    }

    private val sharedPrefsDir = File(appContext.applicationInfo.dataDir, "shared_prefs")
    private val dataBasesDir = File(appContext.applicationInfo.dataDir, "databases")
    private val retainedMedia = appContext.filesDir.resolve(ClipboardMediaCache.DIRECTORY)
    // External storage may be unavailable during recovery and is unnecessary without a journal.
    private fun externalDir() = appContext.getExternalFilesDir(null)
    private val recentlyUsedDir = appContext.filesDir.resolve(RecentlyUsed.DIR_NAME)

    @OptIn(ExperimentalSerializationApi::class)
    fun export(dest: OutputStream, timestamp: Long = System.currentTimeMillis()) = runCatching {
        ZipOutputStream(dest.buffered()).use { zipStream ->
            // shared_prefs (current variant's prefs XML renamed to canonical upstream name)
            writeSharedPrefsTree(sharedPrefsDir, zipStream)
            // databases
            writeFileTree(dataBasesDir, "databases", zipStream)
            if (retainedMedia.isDirectory) writeFileTree(retainedMedia, "clipboard_retained", zipStream)
            PhraseStore.local.backup(zipStream)
            // external
            writeFileTree(
                requireNotNull(externalDir()) { "External files directory is unavailable" },
                "external",
                zipStream,
            )
            // recently_used moved to SharedPreference and should not be exported
            // metadata — write canonical upstream package name so upstream's import accepts it
            zipStream.putNextEntry(ZipEntry("metadata.json"))
            val pkgInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            val metadata = Metadata(
                canonicalExportPackageName,
                pkgInfo.versionCodeCompat,
                Const.versionName,
                timestamp
            )
            json.encodeToStream(metadata, zipStream)
            zipStream.closeEntry()
        }
    }

    private val restoreTransaction by lazy {
        UserDataRestoreTransaction(
            journal = appContext.filesDir.resolve(".user-data-restore"),
            targets = linkedMapOf(
                "shared_prefs" to { sharedPrefsDir },
                "databases" to { dataBasesDir },
                "clipboard_retained" to { retainedMedia },
                PhraseStore.SECTION to { PhraseStore.local.directory },
                "external" to { externalDir() },
                "recently_used" to { recentlyUsedDir },
            ),
            currentPackage = appContext.packageName,
        )
    }

    /** Safe to call during application startup and before every import. */
    fun recoverInterruptedRestoreIfNeeded() {
        val journal = appContext.filesDir.resolve(".user-data-restore")
        recoverIfRestoreJournalExists(journal) {
            val transaction = restoreTransaction
            synchronized(transaction) { transaction.recoverInterruptedRestoreIfNeeded() }
        }
    }

    // Metadata is canonical across variants, but retained attachment URIs use the actual
    // exporting package. Only edit the extracted copy, before starting the live transaction.
    internal fun rebindRetainedMedia(root: File) {
        val media = root.resolve("clipboard_retained")
        val database = root.resolve("databases/clbdb")
        if (!media.isDirectory || !database.isFile) return
        val destination = ClipboardUriStore.retainedPrefix(appContext.packageName)
        val sources = listOf("", ".fx", ".debug", ".fx.debug").map {
            ClipboardUriStore.retainedPrefix(canonicalExportPackageName + it)
        } - destination
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            if (db.version != 9) return
            val updates = mutableListOf<Pair<Long, String>>()
            db.rawQuery(
                "SELECT id, text FROM clipboard WHERE attachment=1 AND " +
                    "text GLOB 'content://*.fileprovider/clipboard_retained/*'", null
            ).use { rows ->
                while (rows.moveToNext()) {
                    val uri = rows.getString(1)
                    val prefix = sources.firstOrNull { uri.startsWith(it) } ?: continue
                    val encoded = uri.substring(prefix.length)
                    val path = Uri.decode(encoded)
                    if (ClipboardMediaCache.hasContentKey(path) && Uri.encode(path, "/") == encoded &&
                        media.resolve(path).isFile
                    ) {
                        updates.add(rows.getLong(0) to destination + encoded)
                    }
                }
            }
            if (updates.isNotEmpty()) db.transaction {
                for ((id, uri) in updates) {
                    execSQL("UPDATE clipboard SET text=? WHERE attachment=1 AND id=?", arrayOf<Any>(uri, id))
                }
            }
        }
    }

    fun import(src: InputStream): Result<Metadata> = synchronized(restoreTransaction) {
        runCatching {
            restoreTransaction.recoverInterruptedRestoreIfNeeded()
            ZipInputStream(src).use { zipStream ->
                withTempDir { tempDir ->
                    zipStream.extract(tempDir)
                    val topLevel = tempDir.listFiles() ?: emptyArray()
                    val importRoot = if (topLevel.size == 1 && topLevel[0].isDirectory) {
                        topLevel[0]
                    } else {
                        tempDir
                    }
                    val metadataFile = File(importRoot, "metadata.json")
                    if (!metadataFile.isFile) errorRuntime(R.string.exception_user_data_metadata)
                    val metadata = json.decodeFromString<Metadata>(metadataFile.readText())
                    if (!isAllowedPackageName(metadata.packageName)) {
                        errorRuntime(
                            R.string.exception_user_data_package_name_mismatch,
                            metadata.packageName,
                        )
                    }
                    require(metadata.versionCode >= 0 && metadata.exportTime > 0 && metadata.versionName.isNotBlank()) {
                        "Invalid user data metadata"
                    }
                    rebindRetainedMedia(importRoot)
                    PhraseStore.local.restore(importRoot) {
                        restoreTransaction.restore(importRoot, metadata.packageName)
                    }
                    metadata
                }
            }
        }
    }
}
