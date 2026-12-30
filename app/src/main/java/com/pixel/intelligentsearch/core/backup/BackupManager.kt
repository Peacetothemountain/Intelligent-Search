package com.pixel.intelligentsearch.core.backup

import com.pixel.intelligentsearch.core.system.WidgetUpdater
import com.pixel.intelligentsearch.core.data.settings.IntSetting
import com.pixel.intelligentsearch.core.data.settings.SettingKey
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import android.content.Context
import android.net.Uri
import android.util.Log
import com.pixel.intelligentsearch.core.currency.CurrencyRateRepository
import com.pixel.intelligentsearch.core.data.HistoryDao
import com.pixel.intelligentsearch.core.data.HistoryEntity
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore
import com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settingsManager: SettingsManager,
    private val historyDao: HistoryDao,
    private val strongBoxSecurityManager: StrongBoxSecurityManager,
    private val widgetUpdater: WidgetUpdater,
    private val currencyRates: CurrencyRateRepository,
    // Outside Hilt (tests) there is no Discover page to back up.
    private val discover: DiscoverBackupPart = DiscoverBackupPart.None
) {
    /** Outside Hilt (tests): the currency schedule is kept by a repository of its own. */
    constructor(
        context: Context,
        settingsManager: SettingsManager,
        historyDao: HistoryDao,
        strongBoxSecurityManager: StrongBoxSecurityManager,
        widgetUpdater: WidgetUpdater
    ) : this(context, settingsManager, historyDao, strongBoxSecurityManager, widgetUpdater, CurrencyRateRepository(context, settingsManager))

    /**
     * The backup passkey kept on this phone; backups made while it is set up open with it (schema 2). Tests set one
     * with a software key, since Robolectric has no Keystore.
     */
    internal var backupPasskey: BackupPasskey
        get() = passkey ?: synchronized(this) { passkey ?: BackupPasskey(context, strongBoxSecurityManager).also { passkey = it } }
        set(value) { synchronized(this) { passkey = value } }
    @Volatile
    private var passkey: BackupPasskey? = null

    /** Test seam for simulating a non-truncatable SAF file channel (e.g. pipe / ESPIPE). */
    internal var channelTruncator: (java.nio.channels.FileChannel, Long) -> Unit = { channel, size ->
        channel.truncate(size)
    }

    /** Test seam allowing non-KDF-benchmark unit tests to lower PBKDF2 iterations within the valid >=10,000 floor. */
    @androidx.annotation.VisibleForTesting
    internal var pbkdf2Iterations: Int = BackupCryptoEngine.PBKDF2_ITERATIONS

    /** Thrown when a backup write cannot verify truncation/size and must fail closed instead of leaving trailing bytes. */
    private class BackupWriteVerificationException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

    companion object {
        /** Authenticates a legacy schema 2 payload as part of a key-slot backup. */
        private val KEY_SLOT_V2_PAYLOAD_AAD = "INTELLIGENT_SEARCH_ENCRYPTED_BACKUP|${BackupKeySlots.SCHEMA_VERSION_V2}".toByteArray(Charsets.UTF_8)
        private const val HARWARE_BACKUP_KEY_ALIAS = "com.pixel.intelligentsearch.hardware_backup_kek"
        private const val HISTORY_LIMIT = 25

        // Real backups are a few KB of settings text; anything near this is not one of ours.
        private const val MAX_BACKUP_BYTES = 4 * 1024 * 1024
        /** A real backup has at most a passkey and a passphrase slot; more is not one of ours. */
        private const val MAX_KEY_SLOTS = 8

        /**
         * What a restore says when the passphrase typed isn't the backup's: what went wrong in the user's words, not
         * the cipher's. It names the passphrase, so the page asks for it again (shouldAskForPassphrase).
         */
        internal const val WRONG_PASSPHRASE = "Incorrect passphrase. It isn't the one this backup was made with."

        /** What every backup file's header names itself. */
        private const val BACKUP_FORMAT = "INTELLIGENT_SEARCH_ENCRYPTED_BACKUP"

        /** What picking a file that isn't a backup (a text file, some other JSON) says. */
        internal const val NOT_A_BACKUP = "That file isn't an Intelligent Search backup."

        /** What a backup file whose contents don't match its checksum, or are cut short, says. */
        internal const val DAMAGED_BACKUP = "This backup file is damaged and can't be restored."

        /** What a file that can't be read at all says. */
        internal const val UNREADABLE_FILE = "That file couldn't be opened as a backup."

        /** What an empty file says. */
        internal const val EMPTY_FILE = "That file is empty, so it isn't a backup."

        /**
         * Backup preferencesMap names mapped to the DataStore keys they restore. A name not listed, like a removed
         * setting's in an older file ("shortcutInline", "adaptiveIconShape", "dynamicIconMasking"), is skipped.
         */
        private val BOOLEAN_SETTING_KEYS = mapOf(
            "searchApps" to SettingsManager.SEARCH_APPS,
            "searchContacts" to SettingsManager.SEARCH_CONTACTS,
            "searchFiles" to SettingsManager.SEARCH_FILES,
            "searchWeb" to SettingsManager.SEARCH_WEB,
            "searchCalculator" to SettingsManager.SEARCH_CALCULATOR,
            "showWallpaper" to SettingsManager.SHOW_WALLPAPER,
            "filesHiddenFiles" to SettingsManager.FILES_HIDDEN_FILES,
            "filesThumbnails" to SettingsManager.FILES_THUMBNAILS,
            "bottomSearch" to SettingsManager.BOTTOM_SEARCH,
            "bottomSearchResult" to SettingsManager.BOTTOM_SEARCH_RESULT,
            "appQuickLaunch" to SettingsManager.APP_QUICK_LAUNCH,
            "contactDirectCall" to SettingsManager.CONTACT_DIRECT_CALL,
            "appFuzzySearch" to SettingsManager.APP_FUZZY_SEARCH,
            "quickSearchHorizontal" to SettingsManager.QUICK_SEARCH_HORIZONTAL,
            "searchPreviousSearches" to SettingsManager.SEARCH_PREVIOUS_SEARCHES
        )
        private val INT_SETTING_KEYS = mapOf(
            "backgroundBlur" to SettingsManager.BACKGROUND_BLUR,
            "backgroundTransparency" to SettingsManager.BACKGROUND_TRANSPARENCY,
            "pillOpacity" to SettingsManager.PILL_OPACITY,
            "webResultsCount" to SettingsManager.WEB_RESULTS_COUNT,
            "contactResultsCount" to SettingsManager.CONTACT_RESULTS_COUNT,
            "fileResultsCount" to SettingsManager.FILE_RESULTS_COUNT,
            "shortcutResultsCount" to SettingsManager.SHORTCUT_RESULTS_COUNT
        )
        private val STRING_SETTING_KEYS = mapOf(
            "theme" to SettingsManager.THEME,
            "searchEngine" to SettingsManager.SEARCH_ENGINE,
            "customSearchEngineUrl" to SettingsManager.CUSTOM_SEARCH_ENGINE_URL,
            "searchPills" to SettingsManager.SEARCH_PILLS,
            "activeIconPack" to SettingsManager.ACTIVE_ICON_PACK,
            "customIconPills" to SettingsManager.CUSTOM_ICON_PILLS
        )

        /**
         * Backup format markers exported into `sharedPreferencesJson` so [restorePayload] knows which scale and
         * semantics the exported file uses, while still blocked from being written directly on restore.
         */
        private val BACKUP_FORMAT_MARKER_KEYS = setOf(
            SettingsManager.PILL_OPACITY_LINEAR_KEY,
            SettingsManager.QUICK_PANEL_CAPS_CHOSEN_APPS_KEY
        )

        private fun isBlockedInternalKey(key: String): Boolean {
            if (key.isBlank() || key.length > 128) return true
            return key in BackupPreferenceSchema.DEVICE_LOCAL_KEYS ||
                key.endsWith("_vault") ||
                key.endsWith("_iv") ||
                key.endsWith("_level") ||
                key.startsWith("saved_passphrase") ||
                key.startsWith("biometric_") ||
                key.startsWith("strongbox_") ||
                key == "blind_seed" ||
                key == "datastore_migration_v1_completed" ||
                key == "profile_1_restored_to_default_v918" ||
                key == "app_night_mode_override_cleared_v1" ||
                key == SettingsManager.STORAGE_VERSION_KEY ||
                key == SettingsManager.PILL_OPACITY_LINEAR_KEY ||
                key == SettingsManager.QUICK_PANEL_CAPS_CHOSEN_APPS_KEY ||
                key in SettingsManager.REMOVED_NAMES
        }

        private fun sharedPrefTypeName(value: Any): String? = when (value) {
            is Boolean -> "BOOLEAN"
            is Int -> "INT"
            is Long -> "LONG"
            is Float -> "FLOAT"
            is String -> "STRING"
            is Set<*> -> "STRING_SET"
            else -> null
        }

        /**
         * Opt-ins that share data, reach the network, or trigger immediate sensitive actions. A backup may switch them
         * off but never on: a file someone else made must not be able to start sharing contacts with assistants,
         * sending clipboard text and keystrokes out, making requests the user turned off (web searches, suggestions,
         * definitions, forecasts, or off-device Calendar address geocoding for Leave-by), or enabling immediate phone
         * dialing. Notifications are read only with Android's notification access, which no backup carries. Each comes with
         * the name its settings row shows, for telling the user which ones a restore left off.
         */
        private val PRIVACY_OPT_INS: Map<SettingKey<Boolean>, String> = mapOf(
            SettingsManager.APP_FUNCTIONS_SHARE_CONTACTS to "Share Contacts with Assistants",
            SettingsManager.APP_FUNCTIONS_SHARE_FILES to "Share Files with Assistants",
            // Runs Google Play services' text reader, which sends Google usage statistics.
            SettingsManager.FILES_IMAGE_TEXT to "Search Text in Images",
            SettingsManager.SEARCH_WEB to "Web Search",
            SettingsManager.SMART_CLIPBOARD_SUGGESTIONS to "Smart Clipboard Suggestions",
            SettingsManager.SEARCH_WEB_SUGGESTIONS to "Web Suggestions",
            SettingsManager.LIVE_CURRENCY_RATES to "Live Currency Rates",
            SettingsManager.AI_ANSWERS_ENABLED to "AI Answers",
            // Runs Google ML Kit Gemini Nano on supported phones and sends Google usage statistics.
            SettingsManager.AI_ON_PHONE to "Use This Phone's AI",
            // Off-device Calendar event address geocoding and immediate phone dialing require explicit user opt-in.
            SettingsManager.TODAY_LEAVE_BY to "Leave-By Time",
            SettingsManager.CONTACT_DIRECT_CALL to "Direct Call",
            // Launch Portal's notification and floating button need permissions this phone may not have granted, and
            // the button draws over other apps; like the opt-ins above, only the user switches them on.
            SettingsManager.NOTIFICATION_SHORTCUT to "Notification Shortcut",
            SettingsManager.FLOATING_SEARCH_BUTTON to "Floating Search Button",
            // Auto-starting voice listening on assistant invocation opens the microphone immediately; require user opt-in.
            SettingsManager.ASSISTANT_STARTS_WITH_VOICE to "Start Assistant with Voice",
            // Retaining dismissed notifications in memory for 24h must never be silently re-enabled by a restored backup.
            SettingsManager.RECALL_DISMISSED_NOTIFICATIONS to "Recall Dismissed Notifications"
        )
        private val PRIVACY_OPT_IN_KEYS = PRIVACY_OPT_INS.keys.mapTo(HashSet()) { it.name }

        private fun isPrivacyOptInKey(key: String): Boolean =
            key in PRIVACY_OPT_IN_KEYS || SettingsManager.keyFor(key)?.name in PRIVACY_OPT_IN_KEYS

        /**
         * Whether restoring [value] into [target] would move a phone searching through Tor off it: another engine, a
         * custom search address, custom search bangs, or overriding customizable shortcuts away from Tor. Only the user leaves Tor.
         */
        private fun leavesTor(torHere: Boolean, target: String, value: String): Boolean = torHere && when {
            target == SettingsManager.SEARCH_ENGINE.name -> !com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(value)
            target == SettingsManager.CUSTOM_SEARCH_ENGINE_URL.name -> true
            target == SettingsManager.CUSTOM_BANGS_JSON.name -> value.isNotBlank() && value.trim() != "[]"
            target.endsWith("_custom_type") && target.removeSuffix("_custom_type") in BackupPreferenceSchema.CUSTOMIZABLE_SHORTCUTS ->
                value != "default"
            target.endsWith("_custom_value") && target.removeSuffix("_custom_value") in BackupPreferenceSchema.CUSTOMIZABLE_SHORTCUTS ->
                value.isNotBlank()
            else -> false
        }

        private const val MAX_CUSTOM_BANGS = 200

        /**
         * Validates restored [SettingsManager.CUSTOM_BANGS_JSON] without re-serializing valid JSON: every entry must be
         * a JSON object with non-blank prefix/name (no control chars), an HTTPS [CustomSearchUrl]-validated `urlTemplate`,
         * and an optional valid Android `targetPackage`, bounded to [MAX_CUSTOM_BANGS] items.
         */
        private fun isValidRestoredCustomBangsJson(json: String): Boolean {
            if (json.isBlank()) return true
            return try {
                val array = org.json.JSONArray(json)
                if (array.length() > MAX_CUSTOM_BANGS) return false
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: return false
                    val prefix = obj.optString("prefix", "")
                    val name = obj.optString("name", "")
                    val urlTemplate = obj.optString("urlTemplate", "")
                    val targetPackage = if (obj.isNull("targetPackage")) "" else obj.optString("targetPackage", "").trim()
                    if (prefix.isBlank() || prefix.length > 32 || prefix.any { it.isISOControl() }) return false
                    if (name.isBlank() || name.length > 128 || name.any { it.isISOControl() }) return false
                    if (com.pixel.intelligentsearch.core.security.CustomSearchUrl.validate(urlTemplate) !is
                        com.pixel.intelligentsearch.core.security.CustomSearchUrl.Validation.Valid
                    ) {
                        return false
                    }
                    if (targetPackage.isNotEmpty() &&
                        !com.pixel.intelligentsearch.core.security.CustomSearchUrl.PACKAGE_NAME_REGEX.matches(targetPackage)
                    ) {
                        return false
                    }
                }
                true
            } catch (_: Exception) {
                false
            } catch (_: StackOverflowError) {
                false
            }
        }

        private fun validCustomValueForType(type: String, value: String): Boolean = when (type) {
            "url" -> com.pixel.intelligentsearch.core.security.CustomSearchUrl.isValidShortcutUrl(value.trim())
            "app" -> com.pixel.intelligentsearch.core.security.CustomSearchUrl.PACKAGE_NAME_REGEX.matches(value.trim())
            "default" -> value.isBlank()
            else -> false
        }

        private fun stringEntryOrLocal(key: String, spObj: JSONObject, localValues: Map<String, *>): String? {
            val obj = spObj.optJSONObject(key)
            if (obj != null && obj.optString("type") == "STRING" && obj.has("value") && !obj.isNull("value")) {
                return obj.optString("value")
            }
            return localValues[key] as? String
        }

        private fun isValidRestoredCustomShortcut(
            target: String,
            value: String,
            spObj: JSONObject,
            localValues: Map<String, *>
        ): Boolean {
            if (target.endsWith("_custom_type")) {
                val shortcut = target.removeSuffix("_custom_type")
                if (shortcut !in BackupPreferenceSchema.CUSTOMIZABLE_SHORTCUTS) return false
                if (value !in BackupPreferenceSchema.CUSTOM_SHORTCUT_TYPES) return false
                if (value == "default") return true
                val effectiveValue = stringEntryOrLocal("${shortcut}_custom_value", spObj, localValues).orEmpty()
                return effectiveValue.isBlank() || validCustomValueForType(value, effectiveValue)
            }
            if (target.endsWith("_custom_value")) {
                val shortcut = target.removeSuffix("_custom_value")
                if (shortcut !in BackupPreferenceSchema.CUSTOMIZABLE_SHORTCUTS) return false
                if (value.isBlank()) return true
                val effectiveType = stringEntryOrLocal("${shortcut}_custom_type", spObj, localValues)
                return if (effectiveType != null && effectiveType in BackupPreferenceSchema.CUSTOM_SHORTCUT_TYPES) {
                    validCustomValueForType(effectiveType, value)
                } else {
                    com.pixel.intelligentsearch.core.security.CustomSearchUrl.isValidShortcutUrl(value.trim()) ||
                        com.pixel.intelligentsearch.core.security.CustomSearchUrl.PACKAGE_NAME_REGEX.matches(value.trim())
                }
            }
            return true
        }

        /** Blank (no custom engine) or an address that passes the same checks as one typed in settings. */
        private fun isValidCustomSearchUrl(url: String): Boolean =
            url.isBlank() || com.pixel.intelligentsearch.core.security.CustomSearchUrl.validate(url) is
                com.pixel.intelligentsearch.core.security.CustomSearchUrl.Validation.Valid

        private fun JSONObject.optNonNullString(key: String, fallback: String = ""): String =
            if (isNull(key)) fallback else optString(key, fallback)
    }

    suspend fun createBackupPayload(): BackupContentPayload = withContext(Dispatchers.IO) {
        val currentSettings = settingsManager.getInitialSettings()
        val historyList = runCatching { historyDao.getSearchHistory().map { it.query } }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; emptyList<String>() }

        // 1. DataStore settings map for backward compatibility
        val prefsMap = mutableMapOf<String, String>()
        prefsMap["theme"] = currentSettings.theme
        prefsMap["searchApps"] = currentSettings.searchApps.toString()
        prefsMap["searchContacts"] = currentSettings.searchContacts.toString()
        prefsMap["searchFiles"] = currentSettings.searchFiles.toString()
        prefsMap["searchWeb"] = currentSettings.searchWeb.toString()
        prefsMap["searchCalculator"] = currentSettings.searchCalculator.toString()
        prefsMap["backgroundBlur"] = currentSettings.backgroundBlur.toString()
        prefsMap["showWallpaper"] = currentSettings.showWallpaper.toString()
        prefsMap["backgroundTransparency"] = currentSettings.backgroundTransparency.toString()
        prefsMap["pillOpacity"] = currentSettings.pillOpacity.toString()
        prefsMap["searchEngine"] = currentSettings.searchEngine
        prefsMap["customSearchEngineUrl"] = currentSettings.customSearchEngineUrl
        prefsMap["filesHiddenFiles"] = currentSettings.filesHiddenFiles.toString()
        prefsMap["filesThumbnails"] = currentSettings.filesThumbnails.toString()
        prefsMap["bottomSearch"] = currentSettings.bottomSearch.toString()
        prefsMap["bottomSearchResult"] = currentSettings.bottomSearchResult.toString()
        prefsMap["searchPills"] = currentSettings.searchPills
        prefsMap["appQuickLaunch"] = currentSettings.appQuickLaunch.toString()
        prefsMap["contactDirectCall"] = currentSettings.contactDirectCall.toString()
        prefsMap["appFuzzySearch"] = currentSettings.appFuzzySearch.toString()
        prefsMap["quickSearchHorizontal"] = currentSettings.quickSearchHorizontal.toString()
        prefsMap["webResultsCount"] = currentSettings.webResultsCount.toString()
        prefsMap["contactResultsCount"] = currentSettings.contactResultsCount.toString()
        prefsMap["fileResultsCount"] = currentSettings.fileResultsCount.toString()
        prefsMap["shortcutResultsCount"] = currentSettings.shortcutResultsCount.toString()
        prefsMap["activeIconPack"] = currentSettings.activeIconPack
        prefsMap["customIconPills"] = currentSettings.customIconPills
        prefsMap["searchPreviousSearches"] = currentSettings.searchPreviousSearches.toString()

        // 2. Comprehensive capture of ALL customizations from PREFERENCES_CUSTOMISATIONS with type fidelity
        val sharedPrefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val allCustomPrefs = sharedPrefs.all
        val spJsonObj = JSONObject()
        for ((k, v) in allCustomPrefs) {
            if (v == null) continue
            if (k !in BACKUP_FORMAT_MARKER_KEYS && (isBlockedInternalKey(k) || BackupPreferenceSchema.isDebugKey(k))) continue
            val itemObj = JSONObject()
            when (v) {
                is Boolean -> {
                    itemObj.put("type", "BOOLEAN")
                    itemObj.put("value", v)
                }
                is Int -> {
                    itemObj.put("type", "INT")
                    itemObj.put("value", v)
                }
                is Long -> {
                    itemObj.put("type", "LONG")
                    itemObj.put("value", v)
                }
                is Float -> {
                    itemObj.put("type", "FLOAT")
                    itemObj.put("value", v.toDouble())
                }
                is String -> {
                    itemObj.put("type", "STRING")
                    itemObj.put("value", v)
                }
                is Set<*> -> {
                    itemObj.put("type", "STRING_SET")
                    val arr = JSONArray()
                    v.forEach { item -> if (item is String) arr.put(item) }
                    itemObj.put("value", arr)
                }
            }
            spJsonObj.put(k, itemObj)
        }

        val currentVersionCode = try {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
        } catch (_: Throwable) { 96 }

        BackupContentPayload(
            schemaVersion = 2,
            exportTimestampMs = System.currentTimeMillis(),
            appVersionCode = currentVersionCode,
            preferencesMap = prefsMap,
            customBangsJson = currentSettings.customBangsJson,
            sectionConfigsJson = "[]", // retired feature; field kept for older readers
            searchHistory = historyList,
            hiddenApps = currentSettings.hiddenApps.toList(),
            sharedPreferencesJson = spJsonObj.toString(),
            discoverJson = runCatching { discover.export() }.getOrElse {
                Log.w("BackupManager", "Discover left out of the backup", it)
                ""
            }
        )
    }

    /**
     * Encrypts the current settings, hidden apps, history and Discover page and writes them to [uri]: with the backup passkey when one
     * is set up (and the [passphrase] too, when given), otherwise with the passphrase, otherwise with this phone's own
     * key. As for automatic backups ([exportAutomatic]), a passkey whose key this phone can no longer read
     * ([BackupPasskey.canWrap]) doesn't stop a backup that has a passphrase: that one opens with the passphrase alone.
     * Returns which of the user's keys open the file (neither, for a file only this phone can open).
     */
    suspend fun exportToFile(uri: Uri, passphrase: String?): Result<WrittenFor> = withContext(Dispatchers.IO) {
        backupResult("exportToFile") {
            val payload = createBackupPayload()
            val plainJson = serializePayload(payload)

            val hwInfo = com.pixel.intelligentsearch.core.security.HardwareSecurityDetector.detect(context)

            val passphraseKey = passphrase?.takeIf { it.isNotBlank() }?.let { pass ->
                val salt = BackupCryptoEngine.generateRandomSalt()
                val passChars = pass.toCharArray()
                val key = try {
                    BackupCryptoEngine.deriveKeyFromPassphrase(passChars, salt, pbkdf2Iterations)
                } finally {
                    com.pixel.intelligentsearch.core.security.MemorySanitizer.wipe(passChars)
                }
                key to salt
            }
            // Attempt single Keystore unwrap via slotFor directly (no separate canWrap pre-check).
            val passkeyEnvelope = if (backupPasskey.isSetUp) {
                tryKeySlotEnvelope(plainJson, hwInfo, passphraseKey)
            } else {
                null
            }
            val withPasskey = passkeyEnvelope != null
            val envelope = if (passkeyEnvelope != null) {
                // With a passkey set up, the backup opens with it, and with the passphrase too when one is given.
                passkeyEnvelope
            } else if (passphraseKey != null) {
                // Passphrase backups are encrypted in software from the passphrase so they restore on
                // any phone; the device Keystore is not involved, so they are not hardware backed.
                passphraseEnvelope(plainJson, passphraseKey.first, passphraseKey.second, hwInfo)
            } else {
                // No passphrase: encrypt with a non-exportable AES-256 key generated inside this phone's
                // Keystore (StrongBox when present, otherwise the TEE). The key never leaves the
                // hardware, so the file only restores on this phone and this install.
                val (key, keyLevel) = strongBoxSecurityManager.getOrCreateSymmetricKey(
                    HARWARE_BACKUP_KEY_ALIAS,
                    purgeIfUnrecoverable = false
                )
                val timestampMs = System.currentTimeMillis()
                val hardwareChip = when (keyLevel) {
                    com.pixel.intelligentsearch.core.security.HardwareSecurityLevel.STRONGBOX -> hwInfo.chipName
                    com.pixel.intelligentsearch.core.security.HardwareSecurityLevel.TEE -> hwInfo.teeName
                    com.pixel.intelligentsearch.core.security.HardwareSecurityLevel.SOFTWARE -> "Android Keystore (software)"
                }.takeIf { it.isNotBlank() }
                val deviceModel = hwInfo.deviceDisplayName.takeIf { it.isNotBlank() }
                val headerHash = BackupCryptoEngine.computeHeaderHash(
                    schemaVersion = BackupCryptoEngine.SCHEMA_VERSION_V3,
                    kdf = null,
                    isHardwareBacked = true,
                    hardwareChip = hardwareChip,
                    deviceModel = deviceModel,
                    timestampMs = timestampMs
                )
                // Keystore keys require randomized encryption and reject a caller-supplied IV, so the
                // cipher generates the IV itself.
                val (iv, cipherBytes) = BackupCryptoEngine.encryptPayloadWithGeneratedIv(
                    plainJson,
                    key,
                    BackupCryptoEngine.v3PayloadAad(headerHash)
                )
                val sha = BackupCryptoEngine.calculateSha256(cipherBytes)

                // isHardwareBacked marks the file as encrypted with this device's Keystore key (import
                // relies on it); hardwareChip records where the key actually landed, since StrongBox can
                // fall back to the TEE and some keystores report software backing.
                EncryptedBackupEnvelope(
                    schemaVersion = BackupCryptoEngine.SCHEMA_VERSION_V3,
                    timestampMs = timestampMs,
                    isHardwareBacked = true,
                    hardwareChip = hardwareChip,
                    deviceModel = deviceModel,
                    kdf = null,
                    cipher = CipherMetadata(ivBase64 = BackupCryptoEngine.encodeBase64(iv)),
                    encryptedPayloadBase64 = BackupCryptoEngine.encodeBase64(cipherBytes),
                    payloadSha256 = sha
                )
            }

            writeEnvelope(uri, envelope)
            WrittenFor(passkey = withPasskey, passphrase = passphraseKey != null)
        }
    }

    /**
     * Writes an automatic backup to [uri], encrypted with a key already derived from the user's passphrase with
     * [salt]. The file is the same as a passphrase export, so it restores on any phone with that passphrase.
     */
    suspend fun exportWithDerivedKey(uri: Uri, key: javax.crypto.SecretKey, salt: ByteArray): Result<Unit> =
        exportAutomatic(uri, key to salt).map { }

    /** Which of the user's keys open an automatic backup just written. */
    data class WrittenFor(val passkey: Boolean, val passphrase: Boolean)

    /**
     * Writes an automatic backup to [uri]: with the backup passkey when one is set up (plus the passphrase key
     * [passphraseKey] when given), otherwise with [passphraseKey] alone, as a passphrase export would. A passkey whose
     * key this phone can no longer read ([BackupPasskey.canWrap]) doesn't stop a backup that has a passphrase too: that
     * one is written for the passphrase alone, which still restores it on any phone. Returns which keys open the file.
     */
    suspend fun exportAutomatic(uri: Uri, passphraseKey: Pair<javax.crypto.SecretKey, ByteArray>?): Result<WrittenFor> = withContext(Dispatchers.IO) {
        backupResult("exportAutomatic") {
            val plainJson = serializePayload(createBackupPayload())
            val hwInfo = com.pixel.intelligentsearch.core.security.HardwareSecurityDetector.detect(context)
            // Single Keystore unwrap via slotFor: falls back to passphraseEnvelope cleanly when unreadable.
            val passkeyEnvelope = if (backupPasskey.isSetUp) {
                tryKeySlotEnvelope(plainJson, hwInfo, passphraseKey)
            } else {
                null
            }
            val withPasskey = passkeyEnvelope != null
            val envelope = when {
                passkeyEnvelope != null -> passkeyEnvelope
                passphraseKey != null -> passphraseEnvelope(plainJson, passphraseKey.first, passphraseKey.second, hwInfo)
                else -> throw IllegalStateException("Automatic backup has no passkey or passphrase to encrypt with")
            }
            writeEnvelope(uri, envelope)
            WrittenFor(passkey = withPasskey, passphrase = passphraseKey != null)
        }
    }

    /**
     * A schema 3 backup of [plainJson]: encrypted once with a random content key, which a passkey slot and, given
     * [passphraseKey] (a key derived from the passphrase, and its salt), a passphrase slot each wrap. Both key slots
     * and the payload bind a canonical SHA-256 digest of all cleartext envelope metadata into GCM AAD.
     * Returns null if the passkey's kept key cannot be read AND [passphraseKey] is available for fallback;
     * throws [PasskeyException] when the passkey is the only key and cannot be read.
     */
    private fun tryKeySlotEnvelope(
        plainJson: String,
        hwInfo: com.pixel.intelligentsearch.core.security.SecurityHardwareInfo,
        passphraseKey: Pair<javax.crypto.SecretKey, ByteArray>?
    ): EncryptedBackupEnvelope? {
        val contentKey = BackupKeySlots.newContentKey()
        try {
            val timestampMs = System.currentTimeMillis()
            val hardwareChip = hwInfo.keyHolderName.takeIf { it.isNotBlank() }
            val deviceModel = hwInfo.deviceDisplayName.takeIf { it.isNotBlank() }
            val passphraseKdf = passphraseKey?.let { (_, salt) ->
                KdfMetadata(
                    iterations = pbkdf2Iterations,
                    saltBase64 = BackupCryptoEngine.encodeBase64(salt)
                )
            }
            var computedHeaderHash: String? = null
            val passkeySlot = backupPasskey.slotFor(contentKey) { credentialId, rpId, prfSaltBase64 ->
                val slots = buildList {
                    add(
                        BackupCryptoEngine.HeaderSlotDescriptor(
                            type = KeySlot.TYPE_PASSKEY,
                            credentialId = credentialId,
                            rpId = rpId,
                            prfSaltBase64 = prfSaltBase64
                        )
                    )
                    if (passphraseKdf != null) {
                        add(
                            BackupCryptoEngine.HeaderSlotDescriptor(
                                type = KeySlot.TYPE_PASSPHRASE,
                                kdf = passphraseKdf
                            )
                        )
                    }
                }
                val hash = BackupCryptoEngine.computeHeaderHash(
                    schemaVersion = BackupKeySlots.SCHEMA_VERSION,
                    kdf = null,
                    isHardwareBacked = false,
                    hardwareChip = hardwareChip,
                    deviceModel = deviceModel,
                    timestampMs = timestampMs,
                    slots = slots
                )
                computedHeaderHash = hash
                hash
            }
            if (passkeySlot == null) {
                if (passphraseKey != null) return null
                throw PasskeyException(BackupPasskey.UNREADABLE)
            }
            val headerHash = checkNotNull(computedHeaderHash) { "Passkey slot did not compute schema 3 header hash" }
            val passphraseSlot = if (passphraseKey != null && passphraseKdf != null) {
                val (key, _) = passphraseKey
                val (iv, wrapped) = BackupKeySlots.wrap(
                    contentKey,
                    key,
                    KeySlot.TYPE_PASSPHRASE,
                    headerHash = headerHash
                )
                KeySlot(
                    type = KeySlot.TYPE_PASSPHRASE,
                    wrapIvBase64 = BackupCryptoEngine.encodeBase64(iv),
                    wrappedKeyBase64 = BackupCryptoEngine.encodeBase64(wrapped),
                    kdf = passphraseKdf
                )
            } else null
            val iv = BackupCryptoEngine.generateRandomIv()
            val cipherBytes = BackupCryptoEngine.encryptPayload(
                plainJson,
                javax.crypto.spec.SecretKeySpec(contentKey, "AES"),
                iv,
                BackupCryptoEngine.v3PayloadAad(headerHash)
            )
            return EncryptedBackupEnvelope(
                schemaVersion = BackupKeySlots.SCHEMA_VERSION,
                timestampMs = timestampMs,
                isHardwareBacked = false,
                hardwareChip = hardwareChip,
                deviceModel = deviceModel,
                kdf = null,
                cipher = CipherMetadata(ivBase64 = BackupCryptoEngine.encodeBase64(iv)),
                encryptedPayloadBase64 = BackupCryptoEngine.encodeBase64(cipherBytes),
                payloadSha256 = BackupCryptoEngine.calculateSha256(cipherBytes),
                keySlots = listOfNotNull(passkeySlot, passphraseSlot)
            )
        } finally {
            com.pixel.intelligentsearch.core.security.MemorySanitizer.wipe(contentKey)
        }
    }

    private fun passphraseEnvelope(
        plainJson: String,
        key: javax.crypto.SecretKey,
        salt: ByteArray,
        hwInfo: com.pixel.intelligentsearch.core.security.SecurityHardwareInfo
    ): EncryptedBackupEnvelope {
        val timestampMs = System.currentTimeMillis()
        val hardwareChip = hwInfo.keyHolderName.takeIf { it.isNotBlank() }
        val deviceModel = hwInfo.deviceDisplayName.takeIf { it.isNotBlank() }
        val kdf = KdfMetadata(
            iterations = pbkdf2Iterations,
            saltBase64 = BackupCryptoEngine.encodeBase64(salt)
        )
        val headerHash = BackupCryptoEngine.computeHeaderHash(
            schemaVersion = BackupCryptoEngine.SCHEMA_VERSION_V3,
            kdf = kdf,
            isHardwareBacked = false,
            hardwareChip = hardwareChip,
            deviceModel = deviceModel,
            timestampMs = timestampMs
        )
        val iv = BackupCryptoEngine.generateRandomIv()
        val cipherBytes = BackupCryptoEngine.encryptPayload(
            plainJson,
            key,
            iv,
            BackupCryptoEngine.v3PayloadAad(headerHash)
        )
        return EncryptedBackupEnvelope(
            schemaVersion = BackupCryptoEngine.SCHEMA_VERSION_V3,
            timestampMs = timestampMs,
            isHardwareBacked = false,
            // Where this phone keeps its keys: a phone without StrongBox must not name a security chip it doesn't use.
            hardwareChip = hardwareChip,
            deviceModel = deviceModel,
            kdf = kdf,
            cipher = CipherMetadata(ivBase64 = BackupCryptoEngine.encodeBase64(iv)),
            encryptedPayloadBase64 = BackupCryptoEngine.encodeBase64(cipherBytes),
            payloadSha256 = BackupCryptoEngine.calculateSha256(cipherBytes)
        )
    }

    /** Serializes [envelope] and writes it to [uri], replacing anything already there. */
    private fun writeEnvelope(uri: Uri, envelope: EncryptedBackupEnvelope) {
        val bytes = serializeEnvelope(envelope).toByteArray(Charsets.UTF_8)
        val expectedSize = bytes.size.toLong()

        var writeSuccess = false
        // Method 1: Try openFileDescriptor with rwt / wt / w (SAF providers often throw on unsupported modes).
        // Track whether the descriptor was opened in a truncating mode so non-truncating "w" never silently leaves
        // trailing stale bytes behind.
        try {
            val (pfd, openedWithTruncate) = openWritableFileDescriptor(uri)
            if (pfd != null) {
                pfd.use { fd ->
                    java.io.FileOutputStream(fd.fileDescriptor).use { fos ->
                        fos.write(bytes)
                        fos.flush()
                        val channel = fos.channel
                        if (!openedWithTruncate) {
                            val writtenPos = try {
                                channel.position()
                            } catch (e: Throwable) {
                                throw BackupWriteVerificationException("Backup descriptor opened without truncation is not seekable.", e)
                            }
                            if (writtenPos != expectedSize) {
                                throw BackupWriteVerificationException(
                                    "Non-truncating backup write ended at unexpected offset: expected $expectedSize, actual $writtenPos."
                                )
                            }
                            try {
                                channelTruncator(channel, expectedSize)
                            } catch (e: Throwable) {
                                throw BackupWriteVerificationException("Could not truncate non-truncating backup descriptor.", e)
                            }
                            val channelSize = try {
                                channel.size()
                            } catch (e: Throwable) {
                                throw BackupWriteVerificationException("Could not verify truncated backup file size.", e)
                            }
                            if (channelSize != expectedSize) {
                                throw BackupWriteVerificationException(
                                    "Backup file size mismatch after truncation: expected $expectedSize, actual $channelSize."
                                )
                            }
                            val statSize = runCatching { fd.statSize }.getOrDefault(-1L)
                            if (statSize >= 0L && statSize != expectedSize) {
                                throw BackupWriteVerificationException(
                                    "Backup descriptor statSize mismatch after truncation: expected $expectedSize, actual $statSize."
                                )
                            }
                        } else {
                            runCatching { channelTruncator(channel, expectedSize) }
                            val isSeekable = runCatching { channel.position() }.isSuccess
                            if (isSeekable) {
                                val channelSize = runCatching { channel.size() }.getOrNull()
                                if (channelSize != null && channelSize != expectedSize) {
                                    throw BackupWriteVerificationException(
                                        "Backup file size mismatch after write: expected $expectedSize, actual $channelSize."
                                    )
                                }
                                val statSize = runCatching { fd.statSize }.getOrDefault(-1L)
                                if (statSize >= 0L && statSize != expectedSize) {
                                    throw BackupWriteVerificationException(
                                        "Backup descriptor statSize mismatch after write: expected $expectedSize, actual $statSize."
                                    )
                                }
                            }
                        }
                        try { fd.fileDescriptor.sync() } catch (_: Throwable) {}
                    }
                }
                writeSuccess = true
            }
        } catch (e: BackupWriteVerificationException) {
            throw e
        } catch (e: Throwable) {
            Log.w("BackupManager", "openFileDescriptor write failed, falling back to openOutputStream", e)
        }

        // Method 2: Fallback to openOutputStream if PFD failed
        if (!writeSuccess) {
            val (os, openedWithTruncate) = openWritableOutputStream(uri)
            if (os == null) {
                throw IllegalArgumentException("Couldn’t write the backup to that file.")
            }
            os.use { stream ->
                stream.write(bytes)
                stream.flush()
                if (!openedWithTruncate) {
                    if (stream !is java.io.FileOutputStream) {
                        throw BackupWriteVerificationException("Non-truncating backup stream cannot be truncated.")
                    }
                    val channel = stream.channel
                    val writtenPos = try {
                        channel.position()
                    } catch (e: Throwable) {
                        throw BackupWriteVerificationException("Non-truncating backup stream is not seekable.", e)
                    }
                    if (writtenPos != expectedSize) {
                        throw BackupWriteVerificationException(
                            "Non-truncating backup stream ended at unexpected offset: expected $expectedSize, actual $writtenPos."
                        )
                    }
                    try {
                        channelTruncator(channel, expectedSize)
                    } catch (e: Throwable) {
                        throw BackupWriteVerificationException("Could not truncate non-truncating backup stream.", e)
                    }
                    val channelSize = try {
                        channel.size()
                    } catch (e: Throwable) {
                        throw BackupWriteVerificationException("Could not verify truncated backup stream size.", e)
                    }
                    if (channelSize != expectedSize) {
                        throw BackupWriteVerificationException(
                            "Backup stream size mismatch after truncation: expected $expectedSize, actual $channelSize."
                        )
                    }
                } else if (stream is java.io.FileOutputStream) {
                    val channel = stream.channel
                    runCatching { channelTruncator(channel, expectedSize) }
                    val isSeekable = runCatching { channel.position() }.isSuccess
                    if (isSeekable) {
                        val channelSize = runCatching { channel.size() }.getOrNull()
                        if (channelSize != null && channelSize != expectedSize) {
                            throw BackupWriteVerificationException(
                                "Backup stream size mismatch after write: expected $expectedSize, actual $channelSize."
                            )
                        }
                    }
                }
            }
        }
    }

    private fun openWritableFileDescriptor(uri: Uri): Pair<android.os.ParcelFileDescriptor?, Boolean> {
        runCatching { context.contentResolver.openFileDescriptor(uri, "rwt") }.getOrNull()?.let { return it to true }
        runCatching { context.contentResolver.openFileDescriptor(uri, "wt") }.getOrNull()?.let { return it to true }
        runCatching { context.contentResolver.openFileDescriptor(uri, "w") }.getOrNull()?.let { return it to false }
        return null to false
    }

    private fun openWritableOutputStream(uri: Uri): Pair<java.io.OutputStream?, Boolean> {
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()?.let { return it to true }
        runCatching { context.contentResolver.openOutputStream(uri, "w") }.getOrNull()?.let { return it to false }
        return null to false
    }

    /** Runs [block], turning any failure other than cancellation into a logged [Result.failure]. */
    private inline fun <T> backupResult(operation: String, block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.e("BackupManager", "$operation failed: ${e.javaClass.simpleName}") // messages can contain the file URI
        // The page shows a failure's message as it is: what the JSON reader or the file system says is said plainly.
        Result.failure(
            when (e) {
                is org.json.JSONException -> IllegalArgumentException(DAMAGED_BACKUP, e)
                is java.io.IOException -> IllegalArgumentException(
                    if (operation.startsWith("export")) "Couldn’t write the backup to that file." else UNREADABLE_FILE, e
                )
                else -> e
            }
        )
    }

    /** Reads a user-picked file, refusing to buffer anything larger than [MAX_BACKUP_BYTES]. */
    private fun readBackupText(uri: Uri): String? =
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_BACKUP_BYTES) {
                    throw IllegalArgumentException(NOT_A_BACKUP)
                }
            }
            out.toString(Charsets.UTF_8.name())
        }

    /**
     * The header of the backup file at [uri]. A failure's message is a plain sentence to show as it is: a file that
     * isn't a backup says so ([NOT_A_BACKUP]), and one that can't be opened at all says that ([UNREADABLE_FILE]).
     */
    fun inspectBackupEnvelope(uri: Uri): Result<EncryptedBackupEnvelope> {
        return try {
            val envelopeJson = readBackupText(uri)
                ?: return Result.failure(IllegalArgumentException(UNREADABLE_FILE))
            if (envelopeJson.isBlank()) {
                return Result.failure(IllegalArgumentException(EMPTY_FILE))
            }
            Result.success(parseEnvelope(envelopeJson))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: Throwable) {
            Result.failure(IllegalArgumentException(UNREADABLE_FILE, e))
        }
    }

    /** A backup file read, checked against its SHA-256, and ready to decrypt. */
    private class VerifiedBackup(val envelope: EncryptedBackupEnvelope, val cipherBytes: ByteArray, val iv: ByteArray)

    private fun readVerified(uri: Uri): VerifiedBackup {
        val envelopeJson = readBackupText(uri)
            ?: throw IllegalArgumentException(UNREADABLE_FILE)

        if (envelopeJson.isBlank()) {
            throw IllegalArgumentException(EMPTY_FILE)
        }

        val envelope = parseEnvelope(envelopeJson)
        require(envelope.schemaVersion in 1..BackupCryptoEngine.SCHEMA_VERSION_V3) { DAMAGED_BACKUP }
        require(envelope.cipher.tagLengthBits == 128) { DAMAGED_BACKUP }

        // Verify integrity
        val cipherBytes = runCatching { BackupCryptoEngine.decodeBase64(envelope.encryptedPayloadBase64) }
            .getOrElse { throw SecurityException(DAMAGED_BACKUP, it) }
        val calculatedSha = BackupCryptoEngine.calculateSha256(cipherBytes)
        if (calculatedSha != envelope.payloadSha256) {
            throw SecurityException(DAMAGED_BACKUP)
        }

        val iv = runCatching { BackupCryptoEngine.decodeBase64(envelope.cipher.ivBase64) }
            .getOrElse { throw SecurityException(DAMAGED_BACKUP, it) }
        require(iv.size == 12) { DAMAGED_BACKUP }
        return VerifiedBackup(envelope, cipherBytes, iv)
    }

    /** The settings in a schema 2 or 3 backup, with the content key unwrapped from [slot] by [kek]. */
    private fun decryptKeySlot(backup: VerifiedBackup, slot: KeySlot, kek: javax.crypto.SecretKey, wrongKey: String): String {
        val headerHash = if (backup.envelope.schemaVersion >= BackupCryptoEngine.SCHEMA_VERSION_V3) {
            BackupCryptoEngine.computeHeaderHash(backup.envelope)
        } else {
            null
        }
        val payloadAad = headerHash?.let { BackupCryptoEngine.v3PayloadAad(it) } ?: KEY_SLOT_V2_PAYLOAD_AAD
        val contentKey = try {
            BackupKeySlots.unwrap(slot, kek, headerHash = headerHash)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw SecurityException(wrongKey, e)
        } catch (e: IllegalArgumentException) {
            throw SecurityException(DAMAGED_BACKUP, e)
        } catch (e: java.security.GeneralSecurityException) {
            throw SecurityException(DAMAGED_BACKUP, e)
        }
        return try {
            BackupCryptoEngine.decryptPayload(backup.cipherBytes, javax.crypto.spec.SecretKeySpec(contentKey, "AES"), backup.iv, payloadAad)
        } catch (e: Throwable) {
            throw SecurityException("This backup could not be decrypted. It may be corrupt.", e)
        } finally {
            com.pixel.intelligentsearch.core.security.MemorySanitizer.wipe(contentKey)
        }
    }

    /** Restores the schema 2 or 3 backup at [uri] with the key its passkey gave ([kek]). */
    suspend fun importWithPasskeyKey(uri: Uri, kek: javax.crypto.SecretKey): Result<Int> = withContext(Dispatchers.IO) {
        backupResult("importWithPasskeyKey") {
            val backup = readVerified(uri)
            val slot = backup.envelope.passkeySlot ?: throw IllegalArgumentException("This backup wasn't made with a passkey.")
            restorePayload(parsePayload(decryptKeySlot(backup, slot, kek, "That passkey doesn't open this backup.")))
        }
    }

    /** Decrypts the backup at [uri], restores it, and returns how many items were restored. */
    /** Restores [uri]: a passphrase backup, or one locked to this phone's Keystore. */
    suspend fun importFromFile(uri: Uri, passphrase: String?): Result<Int> = withContext(Dispatchers.IO) {
        backupResult("importFromFile") {
            val backup = readVerified(uri)
            val envelope = backup.envelope
            val cipherBytes = backup.cipherBytes
            val iv = backup.iv
            val v3PayloadAad = if (envelope.schemaVersion >= BackupCryptoEngine.SCHEMA_VERSION_V3) {
                BackupCryptoEngine.v3PayloadAad(BackupCryptoEngine.computeHeaderHash(envelope))
            } else {
                null
            }

            val decryptedJson: String = if (envelope.keySlots.isNotEmpty()) {
                val slot = envelope.passphraseSlot
                    ?: throw IllegalArgumentException("This backup opens with its passkey. Choose it when Android asks.")
                val kdf = slot.kdf ?: throw IllegalArgumentException("This backup's passphrase details are missing.")
                if (passphrase.isNullOrBlank()) {
                    throw IllegalArgumentException("Passphrase required to decrypt this backup")
                }
                val salt = runCatching { BackupCryptoEngine.decodeBase64(kdf.saltBase64) }
                    .getOrElse { throw IllegalArgumentException(DAMAGED_BACKUP, it) }
                require(salt.size >= 16) { DAMAGED_BACKUP }
                require(kdf.iterations in 10_000..5_000_000) { DAMAGED_BACKUP }
                val passChars = passphrase.toCharArray()
                val key = try {
                    BackupCryptoEngine.deriveKeyFromPassphrase(passChars, salt, kdf.iterations)
                } finally {
                    com.pixel.intelligentsearch.core.security.MemorySanitizer.wipe(passChars)
                }
                decryptKeySlot(backup, slot, key, WRONG_PASSPHRASE)
            } else if (envelope.kdf != null) {
                if (passphrase.isNullOrBlank()) {
                    throw IllegalArgumentException("Passphrase required to decrypt this backup")
                }
                val salt = runCatching { BackupCryptoEngine.decodeBase64(envelope.kdf.saltBase64) }
                    .getOrElse { throw IllegalArgumentException(DAMAGED_BACKUP, it) }
                require(salt.size >= 16) { DAMAGED_BACKUP }
                require(envelope.kdf.iterations in 10_000..5_000_000) { DAMAGED_BACKUP }
                val passChars = passphrase.toCharArray()
                val key = try {
                    BackupCryptoEngine.deriveKeyFromPassphrase(passChars, salt, envelope.kdf.iterations)
                } finally {
                    com.pixel.intelligentsearch.core.security.MemorySanitizer.wipe(passChars)
                }
                try {
                    BackupCryptoEngine.decryptPayload(cipherBytes, key, iv, v3PayloadAad)
                } catch (e: javax.crypto.AEADBadTagException) {
                    throw SecurityException(WRONG_PASSPHRASE)
                } catch (e: Throwable) {
                    throw SecurityException("This backup could not be decrypted. It may be corrupt.", e)
                }
            } else if (envelope.isHardwareBacked) {
                // Never create or purge the key here: a fresh key can't decrypt the file, and purging a
                // briefly unreadable one would orphan every device-bound backup.
                val key = try {
                    strongBoxSecurityManager.getExistingSymmetricKey(HARWARE_BACKUP_KEY_ALIAS)
                } catch (e: Throwable) {
                    throw SecurityException("This phone's backup key could not be read. Try again in a moment.", e)
                } ?: throw SecurityException(
                    "This backup is locked to the phone and install it was made on, and can't be restored here."
                )
                try {
                    BackupCryptoEngine.decryptPayload(cipherBytes, key, iv, v3PayloadAad)
                } catch (e: Throwable) {
                    throw SecurityException("This backup could not be decrypted with this phone's key. It may be corrupt, or from another install.", e)
                }
            } else {
                // One short-lived build wrote device-key files with this flag off, so the device key is tried. Older
                // files made with a key built into the app are refused: anyone with the app could read or forge them.
                val deviceKey = runCatching {
                    strongBoxSecurityManager.getExistingSymmetricKey(HARWARE_BACKUP_KEY_ALIAS)
                }.getOrNull()
                deviceKey?.let { runCatching { BackupCryptoEngine.decryptPayload(cipherBytes, it, iv, v3PayloadAad) }.getOrNull() }
                    ?: throw SecurityException(
                        "This backup was made by an older version of Intelligent Search and can't be restored. Make a new backup with a passphrase."
                    )
            }

            restorePayload(parsePayload(decryptedJson))
        }
    }

    /** What the last restore left as it was: switches on in the file but kept off here, Discover failures, or skipped device-local website cards. */
    class RestoreNotes(
        val leftOff: List<String> = emptyList(),
        val discoverFailed: Boolean = false,
        val skippedSiteCards: Boolean = false
    )

    @Volatile
    var lastRestoreNotes = RestoreNotes()
        private set

    @android.annotation.SuppressLint("UseKtx") // Must inspect commit() boolean result to fail closed on disk write failure.
    private suspend fun restorePayload(payload: BackupContentPayload): Int = withContext(Dispatchers.IO) {
        var restoredCount = 0
        val sharedPrefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        // Read before anything is restored: a phone on Tor stays on Tor whatever the file says.
        val torHere = com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(sharedPrefs)
        // Likewise read first: a phone that keeps no searches gets none from the file.
        val keepsSearches = sharedPrefs[SettingsManager.SEARCH_PREVIOUS_SEARCHES] && !torHere
        // Validate sharedPreferencesJson and Step 2/3 payload bounds before mutating SharedPreferences.
        val parsedPrefsJson = if (payload.sharedPreferencesJson.isNotBlank() && payload.sharedPreferencesJson != "{}") {
            try {
                JSONObject(payload.sharedPreferencesJson).also {
                    require(it.length() <= BackupPreferenceSchema.MAX_KEYS) { DAMAGED_BACKUP }
                }
            } catch (e: org.json.JSONException) {
                throw IllegalArgumentException(DAMAGED_BACKUP, e)
            }
        } else null
        require(payload.preferencesMap.size <= BackupPreferenceSchema.MAX_KEYS) { DAMAGED_BACKUP }
        require(payload.customBangsJson.length <= BackupPreferenceSchema.MAX_STRING_LENGTH) { DAMAGED_BACKUP }
        require(payload.hiddenApps.size <= BackupPreferenceSchema.MAX_STRING_SET_SIZE) { DAMAGED_BACKUP }
        require(payload.hiddenApps.all { it.length <= BackupPreferenceSchema.MAX_STRING_LENGTH }) { DAMAGED_BACKUP }
        require(payload.preferencesMap.values.all { it.length <= BackupPreferenceSchema.MAX_STRING_LENGTH }) { DAMAGED_BACKUP }
        // Files saved before the pill opacity became linear hold 50 for an opaque pill (schema 1 files never say).
        val pillOpacityIsLinear = parsedPrefsJson?.optJSONObject(SettingsManager.PILL_OPACITY_LINEAR_KEY)
            ?.optBoolean("value") == true
        // Files saved before Max Quick Panel Apps capped the chosen apps showed every one of them.
        val quickPanelCapsChosenApps = parsedPrefsJson?.optJSONObject(SettingsManager.QUICK_PANEL_CAPS_CHOSEN_APPS_KEY)
            ?.optBoolean("value") == true
        fun restoredInt(setting: SettingKey<*>?, value: Int): Int =
            if (setting == SettingsManager.PILL_OPACITY && !pillOpacityIsLinear) SettingsManager.pillOpacityFromOldScale(value) else value

        // Stage Step 1 (rich typed preferences), Step 2/3 (legacy schema-1 snapshot, custom bangs, hidden apps),
        // and the pre-cap quick panel fit into one atomic SharedPreferences.Editor commit.
        val editor = sharedPrefs.edit()
        var stagedRestored = 0
        var effectiveContextAware = sharedPrefs[SettingsManager.CONTEXT_AWARE_QUICK_APPS]
        var effectiveSearchPills = sharedPrefs[SettingsManager.SEARCH_PILLS]
        var effectiveShortcutCount = sharedPrefs[SettingsManager.SHORTCUT_RESULTS_COUNT]

        fun hasKeyInParsedPrefs(setting: SettingKey<*>): Boolean =
            parsedPrefsJson != null && setting.allNames.any(parsedPrefsJson::has)

        fun isOnInFile(setting: SettingKey<Boolean>): Boolean =
            if (hasKeyInParsedPrefs(setting)) {
                val name = setting.allNames.first { parsedPrefsJson?.has(it) == true }
                parsedPrefsJson?.optJSONObject(name)?.optBoolean("value") == true
            } else {
                payload.preferencesMap.any { (k, v) -> BOOLEAN_SETTING_KEYS[k] == setting && v.toBooleanStrictOrNull() == true }
            }
        val leftOff = PRIVACY_OPT_INS.filterKeys { !sharedPrefs[it] && isOnInFile(it) }.values.toList()

        // 1. Restore all rich typed preferences from sharedPreferencesJson (Schema 2+)
        if (parsedPrefsJson != null) {
            val spObj = parsedPrefsJson
            val localValues = sharedPrefs.all
            val keys = spObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (isBlockedInternalKey(key) || BackupPreferenceSchema.isDebugKey(key)) continue
                // Older files carry several spellings of one setting: restore it under its canonical name,
                // taking the canonical entry when the file has one.
                val setting = SettingsManager.keyFor(key)
                if (setting != null && key != setting.name && spObj.has(setting.name)) continue
                val target = setting?.name ?: key
                runCatching {
                    val itemObj = spObj.getJSONObject(key)
                    val type = itemObj.optNonNullString("type")
                    // Known keys (including per-shortcut custom actions and pill profiles) must carry the type
                    // the app reads them with. Keys the schema doesn't name must match what is stored here now, and
                    // a key neither names is left out: nothing here vouches for the type it would be read with.
                    val expectedType = BackupPreferenceSchema.expectedType(key)
                        ?: localValues[key]?.let { sharedPrefTypeName(it) }
                    if (expectedType != type) {
                        return@runCatching
                    }
                    when (type) {
                        "BOOLEAN" -> {
                            val boolVal = itemObj.getBoolean("value")
                            if (boolVal && isPrivacyOptInKey(target)) return@runCatching
                            editor.putBoolean(target, boolVal)
                            if (target == SettingsManager.CONTEXT_AWARE_QUICK_APPS.name) {
                                effectiveContextAware = boolVal
                            }
                        }
                        "INT" -> {
                            val intVal = itemObj.getInt("value")
                            val range = (setting as? IntSetting)?.range ?: BackupPreferenceSchema.intRange(key)
                            if (range != null && intVal !in range) return@runCatching
                            val restored = restoredInt(setting, intVal)
                            editor.putInt(target, restored)
                            if (target == SettingsManager.SHORTCUT_RESULTS_COUNT.name) {
                                effectiveShortcutCount = SettingsManager.SHORTCUT_RESULTS_COUNT.sanitize(restored)
                            }
                        }
                        "LONG" -> editor.putLong(target, itemObj.getLong("value"))
                        "FLOAT" -> {
                            val fVal = itemObj.getDouble("value").toFloat()
                            if (fVal.isFinite()) editor.putFloat(target, fVal) else return@runCatching
                        }
                        "STRING" -> {
                            val strVal = itemObj.getString("value")
                            if (strVal.length > BackupPreferenceSchema.MAX_STRING_LENGTH) return@runCatching
                            if (target == SettingsManager.CUSTOM_SEARCH_ENGINE_URL.name && !isValidCustomSearchUrl(strVal)) {
                                return@runCatching
                            }
                            if (target == SettingsManager.CUSTOM_BANGS_JSON.name && !isValidRestoredCustomBangsJson(strVal)) {
                                return@runCatching
                            }
                            if (!isValidRestoredCustomShortcut(target, strVal, spObj, localValues)) return@runCatching
                            if (leavesTor(torHere, target, strVal)) return@runCatching
                            // Gallery's looks from a newer version's format would read as nothing here and be
                            // written over: this phone's own looks stay instead.
                            if (target == SettingsManager.GALLERY_LOOKS.name && strVal.isNotBlank() &&
                                runCatching { JSONObject(strVal).optInt("version", 0) }.getOrDefault(0) > SettingsManager.GALLERY_LOOKS_VERSION
                            ) return@runCatching
                            editor.putString(target, strVal)
                            if (target == SettingsManager.SEARCH_PILLS.name) {
                                effectiveSearchPills = strVal
                            }
                        }
                        "STRING_SET" -> {
                            val arr = itemObj.getJSONArray("value")
                            if (arr.length() > BackupPreferenceSchema.MAX_STRING_SET_SIZE) return@runCatching
                            val set = mutableSetOf<String>()
                            for (i in 0 until arr.length()) {
                                val item = arr.getString(i)
                                if (item.length > BackupPreferenceSchema.MAX_STRING_LENGTH) return@runCatching
                                set.add(item)
                            }
                            editor.putStringSet(target, set)
                        }
                        else -> return@runCatching
                    }
                    // The restored canonical value replaces any old spelling still stored locally.
                    setting?.legacyNames?.forEach(editor::remove)
                    stagedRestored++
                }
            }
            // A widget design's colour sliders from a file older than the HCT seed are HSV, so they mustn't be
            // read as a seed because of a flag this phone set.
            for (design in WidgetDesign.entries) {
                val flag = WidgetSettingsStore.hctFlagKey(design)
                val restoresSliders = listOf("hue", "saturation", "lightness").any { spObj.has("${design.prefix}_custom_$it") }
                if (restoresSliders && !spObj.has(flag)) editor.remove(flag)
                // A file from before the inner pill and circle had their own palette forces them, or not, without
                // a color: they take the default then, not whatever this phone had picked since.
                val pill = "${design.prefix}_lock_pill_color"
                if (spObj.has("${design.prefix}_lock_black") && !spObj.has(pill)) editor.remove(pill)
            }
        }

        // 2 & 3. Apply legacy preferencesMap only for keys absent from parsedPrefsJson (preserving schema-1
        // compatibility without redundantly overwriting Step 1), plus custom bangs and hidden apps.
        payload.preferencesMap.forEach { (k, v) ->
            if (v.length > BackupPreferenceSchema.MAX_STRING_LENGTH) return@forEach
            val restored = BOOLEAN_SETTING_KEYS[k]?.takeUnless { hasKeyInParsedPrefs(it) }?.let { key ->
                v.toBooleanStrictOrNull()
                    ?.takeUnless { it && isPrivacyOptInKey(key.name) }
                    ?.also { boolVal ->
                        editor.put(key, boolVal)
                        if (key == SettingsManager.CONTEXT_AWARE_QUICK_APPS) effectiveContextAware = boolVal
                    }
            } ?: INT_SETTING_KEYS[k]?.takeUnless { hasKeyInParsedPrefs(it) }?.let { key ->
                v.toIntOrNull()
                    ?.takeIf { value -> BackupPreferenceSchema.intRange(key.name)?.contains(value) ?: true }
                    ?.also { intVal ->
                        val finalVal = restoredInt(key, intVal)
                        editor.put(key, finalVal)
                        if (key == SettingsManager.SHORTCUT_RESULTS_COUNT) {
                            effectiveShortcutCount = SettingsManager.SHORTCUT_RESULTS_COUNT.sanitize(finalVal)
                        }
                    }
            } ?: STRING_SETTING_KEYS[k]?.takeUnless { hasKeyInParsedPrefs(it) }?.let { key ->
                if (key == SettingsManager.CUSTOM_SEARCH_ENGINE_URL && !isValidCustomSearchUrl(v)) {
                    null
                } else if (key == SettingsManager.CUSTOM_BANGS_JSON && !isValidRestoredCustomBangsJson(v)) {
                    null
                } else if (leavesTor(torHere, key.name, v)) {
                    null
                } else {
                    editor.put(key, v)
                    if (key == SettingsManager.SEARCH_PILLS) effectiveSearchPills = v
                    v
                }
            }
            if (restored != null) stagedRestored++
        }

        // Restore Custom Bangs & Hidden Apps when absent from parsedPrefsJson (including empty "[]" or emptyList()
        // so clean backups clear prior items).
        if (!hasKeyInParsedPrefs(SettingsManager.CUSTOM_BANGS_JSON) && payload.customBangsJson.isNotBlank()) {
            val rawBangs = payload.customBangsJson
            if (rawBangs.length <= BackupPreferenceSchema.MAX_STRING_LENGTH &&
                !leavesTor(torHere, SettingsManager.CUSTOM_BANGS_JSON.name, rawBangs) &&
                isValidRestoredCustomBangsJson(rawBangs)
            ) {
                editor.put(SettingsManager.CUSTOM_BANGS_JSON, rawBangs)
                stagedRestored++
            }
        }

        if (!hasKeyInParsedPrefs(SettingsManager.HIDDEN_APPS)) {
            val sanitizedHidden = payload.hiddenApps
                .asSequence()
                .filter { it.length <= BackupPreferenceSchema.MAX_STRING_LENGTH }
                .take(BackupPreferenceSchema.MAX_STRING_SET_SIZE)
                .toSet()
            editor.put(SettingsManager.HIDDEN_APPS, sanitizedHidden)
            stagedRestored += sanitizedHidden.size
        }

        if (!quickPanelCapsChosenApps && !effectiveContextAware) {
            val chosen = effectiveSearchPills.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct().size
            if (chosen > effectiveShortcutCount) {
                editor.put(SettingsManager.SHORTCUT_RESULTS_COUNT, chosen)
            }
        }

        if (!editor.commit()) {
            // Fail closed rather than continuing into a half-restored state if storage writes are failing.
            Log.w("BackupManager", "Restored SharedPreferences could not be saved")
            return@withContext 0
        }
        restoredCount += stagedRestored
        // Refresh SettingsManager's shared snapshot synchronously so collectors on Dispatchers.IO or
        // immediate callers don't observe stale values waiting for SharedPreferences' main-looper callback.
        settingsManager.getInitialSettings()

        // Scheduled work lives outside the settings file: a restored Calculator, Live Currency Rates or search engine
        // setting (Tor) can mean the daily rates download must stop. Applied now the settings are in, so a failure
        // restoring the history below can't leave it out of step.
        currencyRates.syncSchedule()
        if (!com.pixel.intelligentsearch.core.security.NetworkPolicy.webAnswersKept(settingsManager.prefs)) {
            com.pixel.intelligentsearch.core.answers.LiveAnswerEngine.purgeDiskCaches(context)
        }

        // Discover's page and quick controls, when the file has them.
        val discoverOutcome = runCatching { discover.restoreDetailed(payload.discoverJson) }.getOrElse {
            Log.w("BackupManager", "Discover could not be restored", it)
            DiscoverBackupPart.RestoreResult(0)
        }
        val discoverParts = discoverOutcome.restoredParts
        restoredCount += discoverParts
        lastRestoreNotes = RestoreNotes(
            leftOff = leftOff,
            discoverFailed = payload.discoverJson.isNotBlank() && discoverParts == 0,
            skippedSiteCards = discoverOutcome.skippedSiteCards
        )

        // 4. Restore Search History, after this phone's own searches: only what it lacks is added, in the room left, so
        // none of its own is moved or dropped.
        val cleanedHistory = payload.searchHistory
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= BackupPreferenceSchema.MAX_STRING_LENGTH }
            .distinct()
            .take(HISTORY_LIMIT)
            .toList()
        if (keepsSearches && cleanedHistory.isNotEmpty()) {
            val local = historyDao.getSearchHistory(HISTORY_LIMIT)
            val seen = local.mapTo(HashSet()) { it.query.lowercase(Locale.ROOT) }
            val before = local.minOfOrNull { it.timestamp } ?: System.currentTimeMillis()
            val entities = cleanedHistory.filter { seen.add(it.lowercase(Locale.ROOT)) }
                .take((HISTORY_LIMIT - local.size).coerceAtLeast(0))
                .mapIndexed { idx, q -> HistoryEntity(query = q, timestamp = before - (idx + 1) * 1000L) }
            if (entities.isNotEmpty()) {
                historyDao.insertSearches(entities)
            }
            restoredCount += entities.size
        }

        // 5. Update Home Screen Widgets immediately
        try {
            widgetUpdater.updateAll()
        } catch (e: Exception) {
            Log.w("BackupManager", "Widget refresh after restore failed", e)
        }

        try {
            com.pixel.intelligentsearch.core.util.IconPackManager.clearCache()
        } catch (_: Throwable) {}

        restoredCount
    }

    private fun serializePayload(payload: BackupContentPayload): String {
        val root = JSONObject()
        root.put("schemaVersion", payload.schemaVersion)
        root.put("exportTimestampMs", payload.exportTimestampMs)
        root.put("appVersionCode", payload.appVersionCode)

        val prefsObj = JSONObject()
        payload.preferencesMap.forEach { (k, v) -> prefsObj.put(k, v) }
        root.put("preferencesMap", prefsObj)

        root.put("customBangsJson", payload.customBangsJson)
        root.put("sectionConfigsJson", payload.sectionConfigsJson)

        val historyArray = JSONArray()
        payload.searchHistory.forEach { historyArray.put(it) }
        root.put("searchHistory", historyArray)

        val hiddenArray = JSONArray()
        payload.hiddenApps.forEach { hiddenArray.put(it) }
        root.put("hiddenApps", hiddenArray)

        root.put("sharedPreferencesJson", payload.sharedPreferencesJson)
        if (payload.discoverJson.isNotEmpty()) root.put("discoverJson", payload.discoverJson)

        return root.toString()
    }

    private fun parsePayload(jsonString: String): BackupContentPayload {
        val root = JSONObject(jsonString)
        val prefsObj = root.optJSONObject("preferencesMap")
        val prefsMap = mutableMapOf<String, String>()
        prefsObj?.keys()?.forEach { k ->
            prefsMap[k] = prefsObj.getString(k)
        }

        val historyArray = root.optJSONArray("searchHistory")
        val history = mutableListOf<String>()
        if (historyArray != null) {
            for (i in 0 until historyArray.length()) {
                history.add(historyArray.getString(i))
            }
        }

        val hiddenArray = root.optJSONArray("hiddenApps")
        val hidden = mutableListOf<String>()
        if (hiddenArray != null) {
            for (i in 0 until hiddenArray.length()) {
                hidden.add(hiddenArray.getString(i))
            }
        }

        return BackupContentPayload(
            schemaVersion = root.optInt("schemaVersion", 2),
            exportTimestampMs = root.optLong("exportTimestampMs", System.currentTimeMillis()),
            appVersionCode = root.optInt("appVersionCode", 96),
            preferencesMap = prefsMap,
            customBangsJson = root.optNonNullString("customBangsJson", "[]"),
            sectionConfigsJson = root.optNonNullString("sectionConfigsJson", "[]"),
            searchHistory = history,
            hiddenApps = hidden,
            sharedPreferencesJson = root.optNonNullString("sharedPreferencesJson", "{}"),
            discoverJson = root.optNonNullString("discoverJson", "")
        )
    }

    private fun serializeEnvelope(envelope: EncryptedBackupEnvelope): String {
        val root = JSONObject()
        root.put("format", envelope.format)
        root.put("schemaVersion", envelope.schemaVersion)
        root.put("timestampMs", envelope.timestampMs)
        root.put("isHardwareBacked", envelope.isHardwareBacked)
        if (envelope.hardwareChip != null) root.put("hardwareChip", envelope.hardwareChip)
        if (envelope.deviceModel != null) root.put("deviceModel", envelope.deviceModel)

        if (envelope.kdf != null) {
            val kdfObj = JSONObject().apply {
                put("algorithm", envelope.kdf.algorithm)
                put("iterations", envelope.kdf.iterations)
                put("saltBase64", envelope.kdf.saltBase64)
                put("keyLengthBits", envelope.kdf.keyLengthBits)
            }
            root.put("kdf", kdfObj)
        }

        val cipherObj = JSONObject().apply {
            put("algorithm", envelope.cipher.algorithm)
            put("ivBase64", envelope.cipher.ivBase64)
            put("tagLengthBits", envelope.cipher.tagLengthBits)
        }
        root.put("cipher", cipherObj)
        root.put("encryptedPayloadBase64", envelope.encryptedPayloadBase64)
        root.put("payloadSha256", envelope.payloadSha256)
        if (envelope.keySlots.isNotEmpty()) {
            root.put("keySlots", JSONArray().apply {
                envelope.keySlots.forEach { slot ->
                    put(JSONObject().apply {
                        put("type", slot.type)
                        put("wrapIvBase64", slot.wrapIvBase64)
                        put("wrappedKeyBase64", slot.wrappedKeyBase64)
                        slot.credentialId?.let { put("credentialId", it) }
                        slot.rpId?.let { put("rpId", it) }
                        slot.prfSaltBase64?.let { put("prfSaltBase64", it) }
                        slot.kdf?.let { kdf ->
                            put("kdf", JSONObject().apply {
                                put("algorithm", kdf.algorithm)
                                put("iterations", kdf.iterations)
                                put("saltBase64", kdf.saltBase64)
                                put("keyLengthBits", kdf.keyLengthBits)
                            })
                        }
                    })
                }
            })
        }

        return root.toString(2)
    }

    /**
     * The backup header in [jsonString]. Anything that isn't one, a text file or some other JSON, fails with the one
     * plain [NOT_A_BACKUP] rather than what the JSON reader says ("No value for cipher").
     */
    private fun parseEnvelope(jsonString: String): EncryptedBackupEnvelope = try {
        parseEnvelopeJson(jsonString).also {
            require(it.format == BACKUP_FORMAT) { NOT_A_BACKUP }
        }
    } catch (e: org.json.JSONException) {
        throw IllegalArgumentException(NOT_A_BACKUP, e)
    }

    private fun parseEnvelopeJson(jsonString: String): EncryptedBackupEnvelope {
        val root = JSONObject(jsonString)
        val kdfObj = root.optJSONObject("kdf")
        val kdf = if (kdfObj != null) {
            KdfMetadata(
                algorithm = kdfObj.optNonNullString("algorithm", "PBKDF2WithHmacSHA256"),
                iterations = kdfObj.optInt("iterations", 65536),
                saltBase64 = kdfObj.getString("saltBase64"),
                keyLengthBits = kdfObj.optInt("keyLengthBits", 256)
            )
        } else null

        val cipherObj = root.getJSONObject("cipher")
        val cipher = CipherMetadata(
            algorithm = cipherObj.optNonNullString("algorithm", "AES/GCM/NoPadding"),
            ivBase64 = cipherObj.getString("ivBase64"),
            tagLengthBits = cipherObj.optInt("tagLengthBits", 128)
        )

        val hwChip = root.optNonNullString("hardwareChip").takeIf { it.isNotBlank() }
        val devModel = root.optNonNullString("deviceModel").takeIf { it.isNotBlank() }
        val schemaVersion = root.optInt("schemaVersion", 1)
        val timestampMs = if (root.has("timestampMs") && !root.isNull("timestampMs")) {
            root.getLong("timestampMs")
        } else if (schemaVersion >= BackupCryptoEngine.SCHEMA_VERSION_V3) {
            throw IllegalArgumentException(DAMAGED_BACKUP)
        } else {
            System.currentTimeMillis()
        }

        return EncryptedBackupEnvelope(
            format = root.optNonNullString("format", BACKUP_FORMAT),
            schemaVersion = schemaVersion,
            timestampMs = timestampMs,
            isHardwareBacked = root.optBoolean("isHardwareBacked", false),
            hardwareChip = hwChip,
            deviceModel = devModel,
            kdf = kdf,
            cipher = cipher,
            encryptedPayloadBase64 = root.getString("encryptedPayloadBase64"),
            payloadSha256 = root.getString("payloadSha256"),
            keySlots = parseKeySlots(root.optJSONArray("keySlots"))
        )
    }

    /** A schema 2 file's slots; one of a type this version doesn't know is left out. */
    private fun parseKeySlots(array: JSONArray?): List<KeySlot> {
        if (array == null) return emptyList()
        return (0 until minOf(array.length(), MAX_KEY_SLOTS)).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            val type = obj.optNonNullString("type")
            if (type != KeySlot.TYPE_PASSKEY && type != KeySlot.TYPE_PASSPHRASE) return@mapNotNull null
            val kdf = obj.optJSONObject("kdf")?.let { k ->
                KdfMetadata(
                    algorithm = k.optNonNullString("algorithm", "PBKDF2WithHmacSHA256"),
                    iterations = k.optInt("iterations", BackupCryptoEngine.PBKDF2_ITERATIONS),
                    saltBase64 = k.getString("saltBase64"),
                    keyLengthBits = k.optInt("keyLengthBits", 256)
                )
            }
            KeySlot(
                type = type,
                wrapIvBase64 = obj.getString("wrapIvBase64"),
                wrappedKeyBase64 = obj.getString("wrappedKeyBase64"),
                credentialId = obj.optNonNullString("credentialId").takeIf { it.isNotBlank() },
                rpId = obj.optNonNullString("rpId").takeIf { it.isNotBlank() },
                prfSaltBase64 = obj.optNonNullString("prfSaltBase64").takeIf { it.isNotBlank() },
                kdf = kdf
            )
        }
    }
}
