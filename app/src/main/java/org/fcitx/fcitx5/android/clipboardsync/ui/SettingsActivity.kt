package org.fcitx.fcitx5.android.clipboardsync.ui

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.clipboardsync.SyncFilterPrefs
import org.fcitx.fcitx5.android.clipboardsync.SyncMedia
import org.fcitx.fcitx5.android.clipboardsync.SyncTarget
import org.fcitx.fcitx5.android.clipboardsync.service.QuickSyncTileService

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings, SettingsFragment())
                .commit()
        }
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onSupportNavigateUp(): Boolean {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
        } else {
            finish()
        }
        return true
    }

    class SettingsFragment : SyncSettingsPreferenceFragment() {

        companion object {
            private const val SERVER_PROFILE_KEY = "server_profile"
            private const val SERVER_PROFILE_TYPE_KEY = "server_profile_type"
            private const val SERVER_PROFILE_CUSTOM_ALIAS_KEY = "server_profile_custom_alias"
            private const val SERVER_ADDRESS_KEY = "server_address"
            private const val DOWNLOAD_PATH_KEY = "download_path"
            private const val DOWNLOAD_PATH_URI_KEY = "download_path_uri"
            private const val QUICK_SYNC_KEY = "quick_sync"
            private const val QUICK_SYNC_UNREACHABLE_KEY = "quick_sync_unreachable"
            private const val SCREENSHOT_SYNC_KEY = "screenshot_sync"
            private const val SYNC_ACCOUNT_KEY = "sync_account"
        }

        private val openDocumentTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                try {
                    requireContext().contentResolver.takePersistableUriPermission(it, flags)
                } catch (_: SecurityException) {
                    Toast.makeText(requireContext(), R.string.sync_storage_access_error, Toast.LENGTH_SHORT).show()
                    return@registerForActivityResult
                }

                val visiblePath = StoragePathUtils.visiblePathFromUriString(it.toString()) ?: it.toString()
                preferenceManager.sharedPreferences?.edit()
                    ?.putString(DOWNLOAD_PATH_KEY, visiblePath)
                    ?.putString(DOWNLOAD_PATH_URI_KEY, it.toString())
                    ?.apply()
                updateDownloadPathSummary()
            }
        }

        private val quickSyncPreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == SyncMedia.SENT || key == SyncMedia.RECEIVED) {
                updateMediaUsage(prefs)
            }
            if (key != QUICK_SYNC_KEY && key != QUICK_SYNC_UNREACHABLE_KEY) {
                return@OnSharedPreferenceChangeListener
            }
            syncQuickSyncSwitchState(prefs)
            context?.let { QuickSyncTileService.requestTileRefresh(it) }
        }

        private val screenshotPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                val prefs = preferenceManager.sharedPreferences ?: return@registerForActivityResult
                if (granted) {
                    prefs.edit().putBoolean(SCREENSHOT_SYNC_KEY, true).apply()
                    findPreference<SwitchPreferenceCompat>(SCREENSHOT_SYNC_KEY)?.isChecked = true
                    MainService.startSyncService(requireContext(), "screenshot-sync-enabled")
                } else {
                    prefs.edit().putBoolean(SCREENSHOT_SYNC_KEY, false).apply()
                    findPreference<SwitchPreferenceCompat>(SCREENSHOT_SYNC_KEY)?.isChecked = false
                    Toast.makeText(
                        requireContext(),
                        R.string.screenshot_sync_permission_denied,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val prefs = preferenceManager.sharedPreferences ?: return
            migrateSyncIntervalPreferenceType(prefs)
            setPreferencesFromResource(R.xml.preferences_local, rootKey)
            removeIconStartIndent(preferenceScreen)
            SyncFilterPrefs.ensureDefaults(prefs)
            initializeServerProfileState()
            findPreference<Preference>(QUICK_SYNC_KEY)?.setOnPreferenceChangeListener { _, newValue ->
                val accepted = MainService.setQuickSyncEnabled(requireContext(), newValue == true)
                if (!accepted) {
                    Toast.makeText(requireContext(), R.string.please_set_server_address, Toast.LENGTH_SHORT).show()
                    showEditor(SyncProfileDialog())
                }
                accepted
            }

            val serverProfilePref = findPreference<Preference>(SERVER_PROFILE_KEY)
            updateServerProfileSummary(serverProfilePref)
            serverProfilePref?.setOnPreferenceClickListener {
                showEditor(SyncProfileDialog())
                true
            }
            findPreference<Preference>(SYNC_ACCOUNT_KEY)?.setOnPreferenceClickListener {
                showEditor(SyncAccountDialog())
                true
            }

            val downloadPref = findPreference<Preference>(DOWNLOAD_PATH_KEY)
            updateDownloadPathSummary()
            downloadPref?.setOnPreferenceClickListener {
                showEditor(SyncStorageDialog())
                true
            }

            val syncFilterPref = findPreference<Preference>(SyncFilterPrefs.PREF_FILTER_ENTRY)
            updateSyncFilterSummary(syncFilterPref)
            syncFilterPref?.setOnPreferenceClickListener {
                openPreferenceFragment(SyncFilterSettingsFragment())
                true
            }

            findPreference<SwitchPreferenceCompat>(SCREENSHOT_SYNC_KEY)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true && !hasScreenshotImagePermission()) {
                    screenshotPermissionLauncher.launch(screenshotImagePermission())
                    false
                } else {
                    if (newValue == true) {
                        MainService.startSyncService(requireContext(), "screenshot-sync-enabled")
                    }
                    true
                }
            }

            findPreference<Preference>("test_connection")?.setOnPreferenceClickListener {
                showServerTest(push = false)
                true
            }
            findPreference<Preference>("test_push")?.setOnPreferenceClickListener {
                showServerTest(push = true)
                true
            }
        }

        private fun showServerTest(push: Boolean) {
            val prefs = preferenceManager.sharedPreferences ?: return
            if (SyncTarget.read(prefs.all).address.isBlank()) {
                Toast.makeText(requireContext(), R.string.please_set_server_address, Toast.LENGTH_SHORT).show()
                showEditor(SyncProfileDialog())
                return
            }
            showEditor(SyncTestDialog.newInstance(push))
        }

        private fun migrateSyncIntervalPreferenceType(prefs: SharedPreferences) {
            val legacyValue = runCatching { prefs.getString("sync_interval", null) }.getOrNull()
                ?.toIntOrNull()
                ?.coerceIn(1, 60)
                ?: return
            prefs.edit().putInt("sync_interval", legacyValue).apply()
        }

        override fun onResume() {
            super.onResume()
            requireActivity().title = getString(R.string.settings_title)
            updateSyncFilterSummary(findPreference(SyncFilterPrefs.PREF_FILTER_ENTRY))
            val prefs = preferenceManager.sharedPreferences
            syncQuickSyncSwitchState(prefs)
            QuickSyncTileService.requestTileRefresh(requireContext())
        }

        override fun onStart() {
            super.onStart()
            val prefs = preferenceManager.sharedPreferences ?: return
            prefs.registerOnSharedPreferenceChangeListener(quickSyncPreferenceListener)
            updateMediaUsage(prefs)
            syncQuickSyncSwitchState(prefs)
        }

        override fun onStop() {
            preferenceManager.sharedPreferences
                ?.unregisterOnSharedPreferenceChangeListener(quickSyncPreferenceListener)
            super.onStop()
        }

        private fun initializeServerProfileState() {
            val prefs = preferenceManager.sharedPreferences ?: return
            val settings = prefs.all
            val changes = SyncTarget.legacyAccountChanges(settings)
            val target = SyncTarget.read(settings + changes)
            val editor = prefs.edit()
            if (changes.isNotEmpty()) {
                changes.forEach { (key, value) -> editor.putString(key, value) }
                editor.putInt(SyncTarget.MIGRATION_VERSION_KEY, 1)
            }
            saveTarget(editor, target)
        }

        private fun saveTarget(editor: SharedPreferences.Editor, target: SyncTarget) {
            editor.putString(SERVER_PROFILE_TYPE_KEY, target.profileKey)
                .putString(SERVER_ADDRESS_KEY, target.address)
                .putString("server_address_${target.profileKey}", target.address)
                .putString("username", target.username)
                .putString("password", target.password)
            if (target.address.isBlank()) {
                editor.putBoolean(QUICK_SYNC_KEY, false)
                editor.putBoolean(QUICK_SYNC_UNREACHABLE_KEY, false)
            }
            editor.apply()
            updateCredentialPreferenceSummary(target.username, target.password)
        }

        private fun updateMediaUsage(prefs: SharedPreferences) {
            fun size(key: String) = Formatter.formatShortFileSize(requireContext(), prefs.getLong(key, 0L))
            findPreference<Preference>("sync_media_usage")?.summary = getString(
                R.string.sync_media_usage_summary, size(SyncMedia.SENT), size(SyncMedia.RECEIVED)
            )
        }

        private fun syncQuickSyncSwitchState(prefs: SharedPreferences?) {
            val sharedPrefs = prefs ?: return
            val enabled = isQuickSyncEnabled(sharedPrefs)
            val unreachable = isQuickSyncUnreachable(sharedPrefs)
            val preference = findPreference<SwitchPreferenceCompat>(QUICK_SYNC_KEY) ?: return
            if (preference.isChecked != enabled) {
                preference.isChecked = enabled
            }
            preference.summary = if (enabled && unreachable) {
                getString(R.string.local_quick_sync_summary_unreachable)
            } else {
                getString(R.string.local_quick_sync_summary)
            }
            findPreference<Preference>(SCREENSHOT_SYNC_KEY)?.isEnabled = enabled
        }

        private fun isQuickSyncEnabled(prefs: SharedPreferences?): Boolean {
            return prefs?.getBoolean(QUICK_SYNC_KEY, false) == true
        }

        private fun isQuickSyncUnreachable(prefs: SharedPreferences?): Boolean {
            return prefs?.getBoolean(QUICK_SYNC_UNREACHABLE_KEY, false) == true
        }

        private fun screenshotImagePermission(): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
        }

        private fun hasScreenshotImagePermission(): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                ContextCompat.checkSelfPermission(
                    requireContext(),
                    screenshotImagePermission()
                ) == PackageManager.PERMISSION_GRANTED
        }

        internal fun selectProfile(profile: SyncProfile, alias: String, address: String) {
            val prefs = preferenceManager.sharedPreferences ?: return
            val target = SyncTarget.select(prefs.all, profile.key, address)
            saveTarget(prefs.edit().putString(SERVER_PROFILE_CUSTOM_ALIAS_KEY, alias), target)
            updateServerProfileSummary(findPreference(SERVER_PROFILE_KEY))
        }

        private fun updateServerProfileSummary(preference: Preference?) {
            val prefs = preferenceManager.sharedPreferences ?: return
            val profile = SyncProfile.selected(prefs)
            val customAlias = prefs.getString(SERVER_PROFILE_CUSTOM_ALIAS_KEY, "").orEmpty().trim()
            val alias = if (profile == SyncProfile.Custom && customAlias.isNotEmpty()) {
                customAlias
            } else {
                getString(profile.label)
            }
            val address = prefs.getString(SERVER_ADDRESS_KEY, "").orEmpty().trim()
            preference?.summary = "$alias\n" + address.ifBlank { getString(R.string.please_set_server_address) }
            findPreference<Preference>("test_push")?.isEnabled = address.isNotBlank()
        }

        private fun updateDownloadPathSummary() {
            val downloadPref = findPreference<Preference>(DOWNLOAD_PATH_KEY)
            val savedUri = preferenceManager.sharedPreferences?.getString(DOWNLOAD_PATH_KEY, null)
            downloadPref?.summary = savedUri?.takeIf { it.isNotBlank() }
                ?: getString(R.string.storage_location_not_set)
        }

        private fun updateSyncFilterSummary(preference: Preference?) {
            val prefs = preferenceManager.sharedPreferences ?: return
            preference?.summary = SyncFilterPrefs.buildSummary(requireContext(), prefs)
        }

        private fun openPreferenceFragment(fragment: PreferenceFragmentCompat) {
            parentFragmentManager.beginTransaction()
                .replace(resolveSettingsContainerId(), fragment)
                .addToBackStack(fragment.javaClass.name)
                .commit()
        }

        private fun resolveSettingsContainerId(): Int {
            return when {
                requireActivity().findViewById<View>(R.id.settings_container) != null -> R.id.settings_container
                else -> R.id.settings
            }
        }

        internal fun pickDownloadDirectory() {
            openDocumentTree.launch(null)
        }

        internal fun setDownloadPath(input: String) {
            val prefs = preferenceManager.sharedPreferences ?: return
            if (input == prefs.getString(DOWNLOAD_PATH_KEY, "")) return
            prefs.edit()
                .putString(DOWNLOAD_PATH_KEY, StoragePathUtils.formatStoragePath(input) ?: input)
                .putString(DOWNLOAD_PATH_URI_KEY, StoragePathUtils.derivePersistableUri(input))
                .apply()
            updateDownloadPathSummary()
        }

        internal fun saveAccount(target: SyncTarget, username: String, password: String) {
            val prefs = preferenceManager.sharedPreferences ?: return
            if (!target.matches(SyncTarget.read(prefs.all))) return
            prefs.edit()
                .putString("username_${target.profileKey}", username)
                .putString("password_${target.profileKey}", password)
                .putString("username", username)
                .putString("password", password)
                .apply()
            updateCredentialPreferenceSummary(username, password)
        }

        private fun updateCredentialPreferenceSummary(username: String, password: String) {
            val usernameSummary = username.ifBlank { getString(R.string.credential_not_set) }
            val passwordSummary = if (password.isBlank()) {
                getString(R.string.credential_not_set)
            } else {
                "*".repeat(password.length.coerceAtMost(16))
            }
            findPreference<Preference>(SYNC_ACCOUNT_KEY)?.summary =
                getString(R.string.sync_account_summary, usernameSummary, passwordSummary)
        }
    }

    class SyncFilterSettingsFragment : SyncSettingsPreferenceFragment() {

        companion object {
            private const val MAX_FILE_SIZE_ENTRY_KEY = "filter_max_file_size_entry"
        }

        private val previewListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in observedKeys) {
                updateFilterPreview()
            }
        }

        private val observedKeys = setOf(
            SyncFilterPrefs.PREF_FILTER_BLOCKED_EXTENSIONS,
            SyncFilterPrefs.PREF_FILTER_MAX_FILE_SIZE,
            SyncFilterPrefs.PREF_FILTER_MAX_FILE_SIZE_UNIT,
            SyncFilterPrefs.PREF_FILTER_MIN_TEXT_CHARS,
            SyncFilterPrefs.PREF_FILTER_MAX_TEXT_CHARS
        )

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_sync_filter, rootKey)
            removeIconStartIndent(preferenceScreen)
            val prefs = preferenceManager.sharedPreferences ?: return
            SyncFilterPrefs.ensureDefaults(prefs)

            findPreference<EditTextPreference>(SyncFilterPrefs.PREF_FILTER_BLOCKED_EXTENSIONS)
                ?.setOnPreferenceChangeListener { preference, newValue ->
                    val normalized = SyncFilterPrefs.extensions(newValue?.toString().orEmpty()).joinToString(", ")
                    (preference as EditTextPreference).text = normalized
                    updateFilterPreview()
                    false
                }

            listOf(
                SyncFilterPrefs.PREF_FILTER_MIN_TEXT_CHARS to SyncFilterPrefs.PREF_FILTER_MAX_TEXT_CHARS,
                SyncFilterPrefs.PREF_FILTER_MAX_TEXT_CHARS to SyncFilterPrefs.PREF_FILTER_MIN_TEXT_CHARS
            ).forEach { (key, peerKey) ->
                findPreference<EditTextPreference>(key)?.setOnPreferenceChangeListener { _, newValue ->
                    persistNormalizedNumericValue(changedKey = key, peerKey = peerKey, newValue = newValue?.toString())
                    false
                }
            }

            findPreference<Preference>(MAX_FILE_SIZE_ENTRY_KEY)?.apply {
                setOnPreferenceClickListener {
                    showEditor(SyncFileSizeDialog())
                    true
                }
            }
            updateFilterPreview()
        }

        override fun onResume() {
            super.onResume()
            requireActivity().title = getString(R.string.sync_filter_title)
            preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(previewListener)
            updateFilterPreview()
        }

        override fun onPause() {
            preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(previewListener)
            super.onPause()
        }

        override fun bindDialogEditText(preference: EditTextPreference, editText: EditText) {
            if (preference.key == SyncFilterPrefs.PREF_FILTER_MIN_TEXT_CHARS ||
                preference.key == SyncFilterPrefs.PREF_FILTER_MAX_TEXT_CHARS
            ) {
                editText.inputType = InputType.TYPE_CLASS_NUMBER
            }
        }

        private fun persistNormalizedNumericValue(changedKey: String, peerKey: String, newValue: String?) {
            val prefs = preferenceManager.sharedPreferences ?: return
            val normalizedValue = newValue?.trim().orEmpty()
            val changedNumber = normalizedValue.toLongOrNull()?.takeIf { it > 0 }
            val peerNumber = prefs.getString(peerKey, null)?.trim()?.toLongOrNull()?.takeIf { it > 0 }

            val editor = prefs.edit()
            if (normalizedValue.isBlank() || changedNumber == null) {
                editor.putString(changedKey, "")
            } else if (peerNumber != null && isMinKey(changedKey) && changedNumber > peerNumber) {
                editor.putString(changedKey, peerNumber.toString())
                editor.putString(peerKey, changedNumber.toString())
            } else if (peerNumber != null && !isMinKey(changedKey) && changedNumber < peerNumber) {
                editor.putString(changedKey, peerNumber.toString())
                editor.putString(peerKey, changedNumber.toString())
            } else {
                editor.putString(changedKey, changedNumber.toString())
            }
            editor.apply()
            syncNumericPreferenceText(changedKey)
            syncNumericPreferenceText(peerKey)
            updateFilterPreview()
        }

        private fun syncNumericPreferenceText(key: String) {
            val value = preferenceManager.sharedPreferences?.getString(key, "").orEmpty()
            findPreference<EditTextPreference>(key)?.text = value
        }

        private fun isMinKey(key: String): Boolean {
            return key == SyncFilterPrefs.PREF_FILTER_MIN_TEXT_CHARS
        }

        private fun updateFilterPreview() {
            val prefs = preferenceManager.sharedPreferences ?: return
            findPreference<Preference>(SyncFilterPrefs.PREF_FILTER_PREVIEW)?.summary =
                SyncFilterPrefs.buildPreview(requireContext(), prefs)
            findPreference<Preference>(MAX_FILE_SIZE_ENTRY_KEY)?.summary =
                buildMaxFileSizeSummary(prefs)
        }

        private fun buildMaxFileSizeSummary(prefs: SharedPreferences): String {
            val state = SyncFilterPrefs.loadState(prefs)
            val sizeValue = state.maxFileSizeValue ?: return getString(R.string.filter_max_file_size_summary)
            return getString(
                R.string.filter_max_file_size_value,
                sizeValue.toString(),
                state.maxFileSizeUnit.prefValue
            )
        }
    }
}

private fun removeIconStartIndent(group: PreferenceGroup?) {
    val preferenceGroup = group ?: return
    preferenceGroup.isIconSpaceReserved = false
    for (index in 0 until preferenceGroup.preferenceCount) {
        val preference = preferenceGroup.getPreference(index)
        preference.isIconSpaceReserved = false
        if (preference is PreferenceGroup) {
            removeIconStartIndent(preference)
        }
    }
}
