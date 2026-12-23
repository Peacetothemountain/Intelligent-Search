package com.pixel.intelligentsearch.feature.appfunctions

import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Process
import android.os.UserHandle
import android.provider.ContactsContract
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.pixel.intelligentsearch.App
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.FileTypeQuery
import com.pixel.intelligentsearch.core.data.FileTypes
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.search.AndroidSettingsSearch
import com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine
import com.pixel.intelligentsearch.core.search.QueryNormalizer
import com.pixel.intelligentsearch.core.security.CustomSearchUrl
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An installed app that matched a search. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppSearchResult(
    /** The app's display name. */
    val name: String,
    /** The app's package name, which can be used to launch it. */
    val packageName: String
)

/** A contact that matched a search. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ContactSearchResult(
    /** The contact's display name. */
    val name: String,
    /** The contact's primary phone number, or an empty string if none is saved. */
    val phoneNumber: String
)

/** The result of a calculation or unit conversion. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class CalculationResult(
    /** The expression that was evaluated. */
    val expression: String,
    /** The formatted answer, for example "42" or "62.14 mi". */
    val result: String
)

/** An indexed file or photo that matched a search. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class FileSearchResult(
    /** The file's display name, including its extension when present. */
    val name: String,
    /** The file's MIME type, for example "application/pdf" or "image/jpeg". */
    val mimeType: String,
    /** The display name of the folder containing the file, or the chosen photos location. */
    val folderName: String
)

/** An Android system settings screen that matched a search. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AndroidSettingSearchResult(
    /** The settings screen's display title, for example "Wi-Fi" or "Battery". */
    val title: String,
    /** The high-level settings category, for example "Network & Internet" or "Battery". */
    val category: String,
    /** The Android Settings intent action that opens this screen. */
    val action: String
)

/** The outcome of an attempt to open an installed personal-profile app. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class OpenAppResult(
    /** Whether the app launch intent was started successfully. */
    val opened: Boolean,
    /** The launched app's display name, or an empty string if the app could not be opened. */
    val appName: String,
    /** The requested package name. */
    val packageName: String,
    /** A short human-readable status message describing the outcome. */
    val message: String
)

/**
 * Lets on-device assistants use Intelligent Search's local index. Everything runs on the device
 * and nothing is sent over the network. Hidden apps are never returned or launched, and contact
 * and file search only work when the user has explicitly opted in to sharing them with assistants.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "IntelligentSearchAppFunctionService",
    appFunctionXmlFileName = "intelligent_search_app_functions"
)
abstract class IntelligentSearchAppFunctions : AppFunctionService() {

    /** Reads only the requested setting keys directly from SharedPreferences, failing closed on error. */
    private inline fun <T> readSettingOrNull(reader: (SharedPreferences) -> T): T? = try {
        reader(SettingsManager.storedPrefs(applicationContext))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Searches the apps installed on this device by name.
     *
     * Returns an empty list if app search is turned off in Intelligent Search.
     *
     * @param query Part of the app name to look for, for example "maps" or "cam".
     * @param limit The maximum number of apps to return, between 1 and 20.
     * @return The matching apps, best matches first.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchApps(query: String, limit: Int): List<AppSearchResult> = withContext(Dispatchers.IO) {
        if (!isDeviceUnlockedForAssistant(applicationContext)) return@withContext emptyList()
        val needle = query.trim().take(128)
        if (needle.isEmpty()) return@withContext emptyList()
        val appSearchConfig = readSettingOrNull { prefs ->
            if (!prefs[SettingsManager.SEARCH_APPS]) null else prefs[SettingsManager.HIDDEN_APPS]
        } ?: return@withContext emptyList()
        val safeLimit = limit.coerceIn(1, 20)
        // Use the warm in-memory search index when the main app has already warmed up (ranking, acronyms, phonetics);
        // keep cold headless AppFunctionService binds lean by scanning cached metadata directly.
        if (App.isFullWarmupStarted()) {
            val personalUser = Process.myUserHandle()
            val indexedHits = runCatching {
                val coordinator = applicationContext.appEntryPoint.unifiedSearchCoordinator()
                if (coordinator.hasIndexedApps()) {
                    coordinator.searchApps(
                        query = needle,
                        limit = safeLimit * 3,
                        keep = { app ->
                            app.packageName !in appSearchConfig && isPersonalProfileApp(app, personalUser)
                        }
                    )
                        .asSequence()
                        .distinctBy { it.packageName }
                        .take(safeLimit)
                        .map { AppSearchResult(name = it.name, packageName = it.packageName) }
                        .toList()
                } else {
                    null
                }
            }.getOrNull()
            if (indexedHits != null) return@withContext indexedHits
        }
        appSearchResults(
            searchApps = true,
            hiddenApps = appSearchConfig,
            query = needle,
            limit = safeLimit
        ) { SystemDataProvider.getAllAppMetadata(applicationContext) }
    }

    /**
     * Searches the user's contacts by name or number.
     *
     * Returns an empty list if contact search or sharing contacts with assistants is turned off in
     * Intelligent Search, or contacts access hasn't been granted.
     *
     * @param query Part of a name or phone number, for example "alex" or "555".
     * @param limit The maximum number of contacts to return, between 1 and 10.
     * @return The matching contacts.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchContacts(query: String, limit: Int): List<ContactSearchResult> = withContext(Dispatchers.IO) {
        if (!isDeviceUnlockedForAssistant(applicationContext)) return@withContext emptyList()
        val needle = query.trim().take(128)
        if (needle.isEmpty()) return@withContext emptyList()
        // Respect the in-app contact search switch and explicit opt-in; fail closed if settings can't be read.
        // The library doesn't expose the calling agent, so its own READ_CONTACTS can't be checked; require
        // the user's explicit opt-in instead.
        val allowed = readSettingOrNull { prefs ->
            prefs[SettingsManager.SEARCH_CONTACTS] && prefs[SettingsManager.APP_FUNCTIONS_SHARE_CONTACTS]
        }
        if (allowed != true) return@withContext emptyList()
        if (applicationContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext emptyList()
        }
        contactSearchResults(applicationContext, needle, limit)
    }

    /**
     * Evaluates a math expression, base conversion or unit conversion offline.
     *
     * Returns null if the calculator is turned off in Intelligent Search.
     *
     * @param expression For example "sqrt(144) + 3", "255 to hex" or "100 km to miles".
     * @return The answer, or null if the expression can't be evaluated.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun calculate(expression: String): CalculationResult? = withContext(Dispatchers.Default) {
        val enabled = readSettingOrNull { it[SettingsManager.SEARCH_CALCULATOR] } ?: return@withContext null
        if (!enabled) return@withContext null
        evaluateCalculation(expression)
    }

    /**
     * Searches the metadata of files and photos the user explicitly shared with Intelligent Search.
     *
     * Never reads file contents and returns an empty list if the device is locked, file search is off,
     * or sharing files with assistants is turned off in Intelligent Search.
     *
     * @param query Part of a file name, folder name, or file type, for example "invoice" or "pdf".
     * @param limit The maximum number of files to return, between 1 and 20.
     * @return The matching indexed files, best matches first.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchFiles(query: String, limit: Int): List<FileSearchResult> = withContext(Dispatchers.IO) {
        if (!isDeviceUnlockedForAssistant(applicationContext)) return@withContext emptyList()
        val needle = query.trim().take(128)
        if (needle.isEmpty()) return@withContext emptyList()
        val allowed = readSettingOrNull { prefs ->
            prefs[SettingsManager.SEARCH_FILES] && prefs[SettingsManager.APP_FUNCTIONS_SHARE_FILES]
        }
        if (allowed != true) return@withContext emptyList()
        val safeLimit = limit.coerceIn(1, 20)
        if (App.isFullWarmupStarted()) {
            val indexedHits = try {
                val coordinator = applicationContext.appEntryPoint.unifiedSearchCoordinator()
                if (!coordinator.hasIndexedFiles()) {
                    null
                } else {
                    val typeQuery = FileTypeQuery.parse(needle)
                    val files = if (typeQuery != null) {
                        coordinator.searchFilesOfType(typeQuery.rest, typeQuery.group, limit = safeLimit)
                    } else {
                        coordinator.searchResultsOnly(
                            rawQuery = needle,
                            includeApps = false,
                            includeContacts = false,
                            includeFiles = true
                        ).files
                    }
                    files.asSequence()
                        .distinctBy { it.uri.ifBlank { "${it.path}:${it.name}" } }
                        .take(safeLimit)
                        .map(::toFileSearchResult)
                        .toList()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (indexedHits != null) return@withContext indexedHits
        }
        fileSearchResults(
            context = applicationContext,
            searchFiles = true,
            shareFilesWithAssistants = true,
            query = needle,
            limit = safeLimit
        ) { UserGrantedFiles.loadAll(applicationContext, SettingsManager.storedPrefs(applicationContext)) }
    }

    /**
     * Searches Android system settings screens available on this device.
     *
     * Returns an empty list if the device is locked or no settings screens match.
     *
     * @param query Name or keyword of a system setting, for example "wifi", "battery", or "bluetooth".
     * @param limit The maximum number of settings screens to return, between 1 and 10.
     * @return The matching Android system settings screens, best matches first.
     */
    private val cachedSettingsSearch: AndroidSettingsSearch by lazy(LazyThreadSafetyMode.PUBLICATION) {
        AndroidSettingsSearch(applicationContext)
    }

    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchAndroidSettings(query: String, limit: Int): List<AndroidSettingSearchResult> = withContext(Dispatchers.IO) {
        androidSettingsSearchResults(applicationContext, query, limit, cachedSettingsSearch)
    }

    /**
     * Opens an installed personal-profile app by package name.
     *
     * Fails closed when the device is locked, app search is turned off, the package is hidden,
     * the package belongs only to a work, clone, or private profile, or no launch intent exists.
     *
     * @param packageName The Android package name of the app to open, for example "com.android.settings".
     * @return The launch outcome, including whether the app was opened and a status message.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openApp(packageName: String): OpenAppResult = withContext(Dispatchers.IO) {
        val pkg = packageName.trim().take(256)
        if (!isDeviceUnlockedForAssistant(applicationContext)) {
            return@withContext OpenAppResult(
                opened = false,
                appName = "",
                packageName = pkg,
                message = "Unlock your device to open apps."
            )
        }
        val appSearchConfig = readSettingOrNull { prefs ->
            prefs[SettingsManager.SEARCH_APPS] to prefs[SettingsManager.HIDDEN_APPS]
        } ?: return@withContext OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "App search is turned off in Intelligent Search."
        )
        openAppResult(
            context = applicationContext,
            searchApps = appSearchConfig.first,
            hiddenApps = appSearchConfig.second,
            packageName = pkg,
            allApps = { SystemDataProvider.getAllAppMetadata(applicationContext) }
        )
    }
}

/**
 * Whether local device data (apps, contacts) may be read for an assistant: requires both credential-encrypted
 * storage unlocked (AFU) and the keyguard unlocked so lock-screen assistant invocations cannot exfiltrate
 * personal data. Fails closed if system services cannot be queried.
 */
internal fun isDeviceUnlockedForAssistant(context: Context): Boolean {
    if (!androidx.core.os.UserManagerCompat.isUserUnlocked(context)) return false
    return runCatching {
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    }.getOrDefault(false)
}

/**
 * Only personal-profile apps belonging to the current user may be returned to personal-profile assistants,
 * since [AppSearchResult] carries no `UserHandle` and must never leak Work, Clone, or Private Space apps.
 */
internal fun isPersonalProfileApp(
    app: AppItem,
    personalUser: UserHandle = Process.myUserHandle()
): Boolean = !app.isPrivateProfile &&
    app.profileType == ProfileType.PERSONAL &&
    (app.userHandle == null || app.userHandle == personalUser)

/** Context-gated variant of [appSearchResults] enforcing [isDeviceUnlockedForAssistant]. */
internal suspend fun appSearchResults(
    context: Context,
    settings: IntelligentSearchSettings?,
    query: String,
    limit: Int,
    allApps: suspend () -> List<AppItem>
): List<AppSearchResult> {
    if (!isDeviceUnlockedForAssistant(context)) return emptyList()
    return appSearchResults(settings, query, limit, allApps)
}

/**
 * What [IntelligentSearchAppFunctions.searchApps] returns for [query]: the apps from [allApps] whose name holds it,
 * names starting with it first. Nothing while the user has app search off, as in the app itself, nor when [settings]
 * can't be read (null), so hidden apps never show by mistake.
 */
internal suspend fun appSearchResults(
    settings: IntelligentSearchSettings?,
    query: String,
    limit: Int,
    allApps: suspend () -> List<AppItem>
): List<AppSearchResult> {
    if (settings == null || !settings.searchApps) return emptyList()
    return appSearchResults(
        searchApps = true,
        hiddenApps = settings.hiddenApps,
        query = query,
        limit = limit,
        allApps = allApps
    )
}

private suspend fun appSearchResults(
    searchApps: Boolean,
    hiddenApps: Set<String>,
    query: String,
    limit: Int,
    allApps: suspend () -> List<AppItem>
): List<AppSearchResult> {
    val needle = query.trim().take(128)
    if (needle.isEmpty() || !searchApps) return emptyList()
    val foldedNeedle = QueryNormalizer.normalize(needle)
    val safeLimit = limit.coerceIn(1, 20)
    val personalUser = Process.myUserHandle()
    val ranked = ArrayList<Pair<Int, AppItem>>()
    for (app in allApps()) {
        if (app.packageName in hiddenApps || !isPersonalProfileApp(app, personalUser)) continue
        val tier = appMatchTier(app.name, needle, foldedNeedle)
        if (tier > 0) ranked.add(tier to app)
    }
    ranked.sortWith(
        compareByDescending<Pair<Int, AppItem>> { it.first }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.second.name }
    )
    val seen = HashSet<String>(safeLimit * 2)
    val results = ArrayList<AppSearchResult>(minOf(safeLimit, ranked.size))
    for (i in 0 until ranked.size) {
        val app = ranked[i].second
        if (seen.add(app.packageName)) {
            results.add(AppSearchResult(name = app.name, packageName = app.packageName))
            if (results.size >= safeLimit) break
        }
    }
    return results
}

private fun appMatchTier(name: String, rawNeedle: String, foldedNeedle: String): Int {
    if (name.startsWith(rawNeedle, ignoreCase = true)) return 4
    val foldedName = QueryNormalizer.normalize(name)
    if (foldedNeedle.isNotEmpty() && foldedName.startsWith(foldedNeedle)) return 4
    if (foldedNeedle.length in 2..6 && !foldedNeedle.contains(' ')) {
        val initials = QueryNormalizer.extractInitials(name)
        val camel = QueryNormalizer.extractCamelCaseInitials(name)
        if (initials == foldedNeedle || camel == foldedNeedle) return 3
        if (initials.startsWith(foldedNeedle) || camel.startsWith(foldedNeedle)) return 2
    }
    if (name.contains(rawNeedle, ignoreCase = true)) return 2
    if (foldedNeedle.isNotEmpty() && foldedName.contains(foldedNeedle)) return 1
    return 0
}

/**
 * What [IntelligentSearchAppFunctions.calculate] returns for [expression]: null while the user has the calculator
 * off, as in the app itself (or [settings] can't be read), or when it can't be worked out.
 */
internal fun calculation(settings: IntelligentSearchSettings?, expression: String): CalculationResult? {
    if (settings?.searchCalculator != true) return null
    return evaluateCalculation(expression)
}

private fun evaluateCalculation(expression: String): CalculationResult? {
    val input = expression.trim().take(256)
    val text = when (val result = MathematicalExpressionEngine.evaluate(input) ?: return null) {
        is MathematicalExpressionEngine.MathEvaluationResult.Computation -> result.formattedResult
        is MathematicalExpressionEngine.MathEvaluationResult.UnitConversion -> result.formatted
        is MathematicalExpressionEngine.MathEvaluationResult.Bitwise -> result.expression.substringAfterLast(" = ")
    }
    return CalculationResult(expression = input, result = text)
}

private data class ContactCandidate(
    val name: String,
    val phoneNumber: String,
    val rank: Int
)

/**
 * The contacts [IntelligentSearchAppFunctions.searchContacts] returns: names and primary phone numbers only, so
 * contacts' email addresses aren't read at all. Prefers `IS_SUPER_PRIMARY`, then `IS_PRIMARY`, then the first
 * matched phone row for each contact.
 */
internal suspend fun contactSearchResults(context: Context, query: String, limit: Int): List<ContactSearchResult> =
    withContext(Dispatchers.IO) {
        if (!isDeviceUnlockedForAssistant(context)) return@withContext emptyList()
        val needle = query.trim().take(128)
        if (needle.isEmpty()) return@withContext emptyList()
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext emptyList()
        }
        val safeLimit = limit.coerceIn(1, 10)
        val byKey = LinkedHashMap<String, ContactCandidate>()
        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI.buildUpon()
                .appendPath(needle)
                .build()
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.IS_PRIMARY
            )
            val sortOrder = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC, " +
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, " +
                "${ContactsContract.CommonDataKinds.Phone.IS_PRIMARY} DESC"
            context.contentResolver.query(uri, projection, null, null, sortOrder)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val idIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val lookupKeyIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
                val superPrimaryIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY)
                val primaryIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.IS_PRIMARY)

                var scannedRows = 0
                while (cursor.moveToNext() && scannedRows < 100) {
                    scannedRows++
                    val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) cursor.getString(nameIndex).orEmpty() else ""
                    val number = if (numberIndex >= 0 && !cursor.isNull(numberIndex)) cursor.getString(numberIndex).orEmpty() else ""
                    if (name.isBlank() && number.isBlank()) continue
                    val id = if (idIndex >= 0 && !cursor.isNull(idIndex)) cursor.getLong(idIndex) else 0L
                    val lookupKey = if (lookupKeyIndex >= 0 && !cursor.isNull(lookupKeyIndex)) cursor.getString(lookupKeyIndex).orEmpty() else ""
                    val lookupUri = ContactsContract.Contacts.getLookupUri(id, lookupKey)?.toString().orEmpty()
                    val key = lookupUri.ifEmpty { if (id > 0L) "id:$id" else "$name:$number" }
                    val isSuperPrimary = superPrimaryIndex >= 0 && !cursor.isNull(superPrimaryIndex) && cursor.getInt(superPrimaryIndex) != 0
                    val isPrimary = primaryIndex >= 0 && !cursor.isNull(primaryIndex) && cursor.getInt(primaryIndex) != 0
                    val rank = when {
                        isSuperPrimary -> 2
                        isPrimary -> 1
                        else -> 0
                    }
                    val existing = byKey[key]
                    if (existing == null) {
                        if (byKey.size >= safeLimit) continue
                        byKey[key] = ContactCandidate(name = name, phoneNumber = number, rank = rank)
                    } else if ((rank > existing.rank || existing.phoneNumber.isBlank()) && number.isNotBlank()) {
                        byKey[key] = existing.copy(phoneNumber = number, rank = rank)
                    }
                }
            }
        } catch (_: Throwable) {}
        byKey.values.map { ContactSearchResult(name = it.name, phoneNumber = it.phoneNumber) }
    }

/**
 * Extracts a clean display folder name from [file] without leaking content URIs or full storage paths.
 */
internal fun extractFileFolderName(file: FileItem): String {
    val rawPath = file.path.trim().trimEnd('/')
    if (rawPath.isEmpty()) return ""
    if (rawPath == UserGrantedFiles.PICKED_MEDIA_LOCATION) return rawPath
    val suffix = "/${file.name}"
    val folderPath = when {
        file.name.isNotEmpty() && rawPath.endsWith(suffix, ignoreCase = true) ->
            rawPath.dropLast(suffix.length)
        file.name.isNotEmpty() && rawPath.equals(file.name, ignoreCase = true) ->
            ""
        else -> rawPath
    }.trimEnd('/')
    if (folderPath.isEmpty()) return ""
    return folderPath.substringAfterLast('/')
}

private fun toFileSearchResult(file: FileItem): FileSearchResult = FileSearchResult(
    name = file.name,
    mimeType = file.mimeType,
    folderName = extractFileFolderName(file)
)

/**
 * What [IntelligentSearchAppFunctions.searchFiles] returns for [query]: metadata-only matches from [allFiles]
 * when the device is unlocked and both file search and assistant file sharing opt-in are enabled.
 */
internal suspend fun fileSearchResults(
    context: Context,
    searchFiles: Boolean,
    shareFilesWithAssistants: Boolean,
    query: String,
    limit: Int,
    allFiles: suspend () -> List<FileItem>
): List<FileSearchResult> {
    if (!isDeviceUnlockedForAssistant(context)) return emptyList()
    if (!searchFiles || !shareFilesWithAssistants) return emptyList()
    val needle = query.trim().take(128)
    if (needle.isEmpty()) return emptyList()
    val typeQuery = FileTypeQuery.parse(needle)
    val effectiveNeedle = typeQuery?.rest ?: needle
    val foldedNeedle = QueryNormalizer.normalize(effectiveNeedle)
    val safeLimit = limit.coerceIn(1, 20)
    val ranked = ArrayList<Pair<Int, FileItem>>()
    for (file in allFiles()) {
        if (typeQuery != null && FileTypes.groupOf(file) != typeQuery.group) continue
        if (typeQuery != null && effectiveNeedle.isEmpty()) {
            ranked.add(1 to file)
            continue
        }
        val folderName = extractFileFolderName(file)
        val tier = fileMatchTier(file, effectiveNeedle, foldedNeedle, folderName)
        if (tier > 0) ranked.add(tier to file)
    }
    ranked.sortWith(
        compareByDescending<Pair<Int, FileItem>> { it.first }
            .thenByDescending { it.second.lastModifiedMs }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.second.name }
    )
    val seen = HashSet<String>(safeLimit * 2)
    val results = ArrayList<FileSearchResult>(minOf(safeLimit, ranked.size))
    for (i in 0 until ranked.size) {
        val file = ranked[i].second
        val dedupKey = file.uri.ifBlank { "${file.path}:${file.name}" }
        if (seen.add(dedupKey)) {
            results.add(toFileSearchResult(file))
            if (results.size >= safeLimit) break
        }
    }
    return results
}

private fun fileMatchTier(file: FileItem, rawNeedle: String, foldedNeedle: String, folderName: String): Int {
    if (file.name.startsWith(rawNeedle, ignoreCase = true)) return 4
    val foldedName = QueryNormalizer.normalize(file.name)
    if (foldedNeedle.isNotEmpty() && foldedName.startsWith(foldedNeedle)) return 4
    if (file.name.contains(rawNeedle, ignoreCase = true)) return 3
    if (foldedNeedle.isNotEmpty() && foldedName.contains(foldedNeedle)) return 2
    if (folderName.contains(rawNeedle, ignoreCase = true)) return 1
    val foldedFolder = QueryNormalizer.normalize(folderName)
    if (foldedNeedle.isNotEmpty() && foldedFolder.contains(foldedNeedle)) return 1
    if (file.mimeType.contains(rawNeedle, ignoreCase = true)) return 1
    if (foldedNeedle.contains(' ')) {
        val tokens = foldedNeedle.split(' ').filter { it.isNotEmpty() }
        if (tokens.size > 1 && tokens.all { token ->
                foldedName.contains(token) || foldedFolder.contains(token) || file.mimeType.contains(token, ignoreCase = true)
            }
        ) {
            return 1
        }
    }
    return 0
}

/** Maps an [com.pixel.intelligentsearch.core.search.AndroidSettingsCatalog] `iconType` key to a readable Android Settings category label. */
internal fun androidSettingCategoryFor(iconType: String): String = when (iconType) {
    "wifi", "network", "mobile_network", "data_usage", "airplane", "vpn" -> "Network & Internet"
    "bluetooth", "nfc", "contactless", "cast" -> "Connected Devices"
    "battery", "battery_saver" -> "Battery"
    "display", "night_light", "auto_rotate", "screen_saver" -> "Display"
    "wallpaper" -> "Wallpaper & Style"
    "sound", "dnd" -> "Sound & Vibration"
    "notifications", "notification_access" -> "Notifications"
    "apps", "default_apps", "is_web", "home_app", "overlay", "write_settings",
    "unknown_apps", "all_files_access", "usage_access", "is_contacts" -> "Apps"
    "storage" -> "Storage"
    "location" -> "Location"
    "privacy" -> "Privacy"
    "security" -> "Security"
    "passwords", "accounts" -> "Passwords & Accounts"
    "wallet" -> "Wallet"
    "accessibility", "captions" -> "Accessibility"
    "languages", "regional", "keyboard", "dictionary", "voice_input", "tts" -> "System & Input"
    "date_time", "printing", "developer", "about", "system_update", "satellite" -> "System"
    else -> "Settings"
}

/**
 * What [IntelligentSearchAppFunctions.searchAndroidSettings] returns for [query]: Android system settings
 * pages (never Intelligent Search internal routes or hidden-app App Info pages), gated on device unlock.
 */
internal fun androidSettingsSearchResults(
    context: Context,
    query: String,
    limit: Int,
    settingsSearch: AndroidSettingsSearch = AndroidSettingsSearch(context)
): List<AndroidSettingSearchResult> {
    if (!isDeviceUnlockedForAssistant(context)) return emptyList()
    val needle = query.trim().take(128)
    if (needle.isEmpty()) return emptyList()
    val safeLimit = limit.coerceIn(1, 10)
    return settingsSearch.search(needle, findApps = { emptyList() })
        .asSequence()
        .filter { it.appRoute == null && it.app == null }
        .mapNotNull { item ->
            val action = item.intent.action?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AndroidSettingSearchResult(
                title = item.title,
                category = androidSettingCategoryFor(item.iconType),
                action = action
            )
        }
        .distinctBy { it.action }
        .take(safeLimit)
        .toList()
}

/**
 * Context- and settings-gated implementation of [IntelligentSearchAppFunctions.openApp].
 * Enforces device unlock, `SEARCH_APPS`, non-hidden apps, personal-profile isolation, valid package syntax,
 * and `PackageManager.getLaunchIntentForPackage` with `FLAG_ACTIVITY_NEW_TASK`.
 */
internal suspend fun openAppResult(
    context: Context,
    settings: IntelligentSearchSettings?,
    packageName: String,
    allApps: suspend () -> List<AppItem>,
    launchIntentForPackage: (String) -> Intent? = { context.packageManager.getLaunchIntentForPackage(it) },
    startLauncherActivity: (Intent) -> Unit = { context.startActivity(it) }
): OpenAppResult {
    val pkg = packageName.trim().take(256)
    if (!isDeviceUnlockedForAssistant(context)) {
        return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "Unlock your device to open apps."
        )
    }
    if (settings == null || !settings.searchApps) {
        return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "App search is turned off in Intelligent Search."
        )
    }
    return openAppResult(
        context = context,
        searchApps = true,
        hiddenApps = settings.hiddenApps,
        packageName = pkg,
        allApps = allApps,
        launchIntentForPackage = launchIntentForPackage,
        startLauncherActivity = startLauncherActivity
    )
}

internal suspend fun openAppResult(
    context: Context,
    searchApps: Boolean,
    hiddenApps: Set<String>,
    packageName: String,
    allApps: suspend () -> List<AppItem>,
    launchIntentForPackage: (String) -> Intent? = { context.packageManager.getLaunchIntentForPackage(it) },
    startLauncherActivity: (Intent) -> Unit = { context.startActivity(it) }
): OpenAppResult {
    val pkg = packageName.trim().take(256)
    if (!isDeviceUnlockedForAssistant(context)) {
        return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "Unlock your device to open apps."
        )
    }
    if (!searchApps) {
        return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "App search is turned off in Intelligent Search."
        )
    }
    if (pkg.isEmpty() || !CustomSearchUrl.PACKAGE_NAME_REGEX.matches(pkg)) {
        return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "Invalid app package name."
        )
    }
    if (pkg in hiddenApps) {
        return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "App cannot be opened."
        )
    }
    val personalUser = Process.myUserHandle()
    val personalApp = allApps().firstOrNull { it.packageName == pkg && isPersonalProfileApp(it, personalUser) }
        ?: return OpenAppResult(
            opened = false,
            appName = "",
            packageName = pkg,
            message = "App cannot be opened."
        )
    val launchIntent = runCatching { launchIntentForPackage(pkg) }.getOrNull()
        ?: return OpenAppResult(
            opened = false,
            appName = personalApp.name,
            packageName = pkg,
            message = "No launchable activity found for ${personalApp.name}."
        )
    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching {
        startLauncherActivity(launchIntent)
        OpenAppResult(
            opened = true,
            appName = personalApp.name,
            packageName = pkg,
            message = "Opened ${personalApp.name}."
        )
    }.getOrElse {
        OpenAppResult(
            opened = false,
            appName = personalApp.name,
            packageName = pkg,
            message = "Could not open ${personalApp.name}."
        )
    }
}
