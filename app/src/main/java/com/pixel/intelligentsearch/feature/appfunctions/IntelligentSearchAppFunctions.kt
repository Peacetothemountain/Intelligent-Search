package com.pixel.intelligentsearch.feature.appfunctions

import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.pixel.intelligentsearch.App
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine
import com.pixel.intelligentsearch.core.search.QueryNormalizer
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

/**
 * Lets on-device assistants use Intelligent Search's local index. Everything runs on the device
 * and nothing is sent over the network. Hidden apps are never returned, and contact search only
 * works when the user has granted contacts access and opted in to sharing contacts with assistants.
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
        if (!androidx.core.os.UserManagerCompat.isUserUnlocked(applicationContext)) return@withContext emptyList()
        val needle = query.trim().take(128)
        if (needle.isEmpty()) return@withContext emptyList()
        val appSearchConfig = readSettingOrNull { prefs ->
            if (!prefs[SettingsManager.SEARCH_APPS]) null else prefs[SettingsManager.HIDDEN_APPS]
        } ?: return@withContext emptyList()
        val safeLimit = limit.coerceIn(1, 20)
        // Use the warm in-memory search index when the main app has already warmed up (ranking, acronyms, phonetics);
        // keep cold headless AppFunctionService binds lean by scanning cached metadata directly.
        if (App.isFullWarmupStarted()) {
            val indexedHits = runCatching {
                val coordinator = applicationContext.appEntryPoint.unifiedSearchCoordinator()
                if (coordinator.hasIndexedApps()) {
                    coordinator.searchApps(needle, limit = safeLimit + appSearchConfig.size + 4)
                        .asSequence()
                        .filter { it.packageName !in appSearchConfig && !it.isPrivateProfile }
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
        if (!androidx.core.os.UserManagerCompat.isUserUnlocked(applicationContext)) return@withContext emptyList()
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
    allApps: suspend () -> List<com.pixel.intelligentsearch.core.data.AppItem>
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
    allApps: suspend () -> List<com.pixel.intelligentsearch.core.data.AppItem>
): List<AppSearchResult> {
    val needle = query.trim().take(128)
    if (needle.isEmpty() || !searchApps) return emptyList()
    val foldedNeedle = QueryNormalizer.normalize(needle)
    val safeLimit = limit.coerceIn(1, 20)
    val ranked = ArrayList<Pair<Int, com.pixel.intelligentsearch.core.data.AppItem>>()
    for (app in allApps()) {
        if (app.packageName in hiddenApps || app.isPrivateProfile) continue
        val tier = appMatchTier(app.name, needle, foldedNeedle)
        if (tier > 0) ranked.add(tier to app)
    }
    ranked.sortWith(
        compareByDescending<Pair<Int, com.pixel.intelligentsearch.core.data.AppItem>> { it.first }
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

/**
 * The contacts [IntelligentSearchAppFunctions.searchContacts] returns: names and numbers only, so the contacts'
 * email addresses and other numbers aren't read at all.
 */
internal suspend fun contactSearchResults(context: Context, query: String, limit: Int): List<ContactSearchResult> =
    SystemDataProvider.getContacts(context, query, forActions = false)
        .take(limit.coerceIn(1, 10))
        .map { ContactSearchResult(name = it.name, phoneNumber = it.phoneNumber) }
