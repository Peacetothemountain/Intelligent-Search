package com.pixel.intelligentsearch.core.data

import com.pixel.intelligentsearch.core.util.storageContext
import com.pixel.intelligentsearch.core.data.settings.get
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Process
import android.provider.BaseColumns
import android.util.Log
import androidx.core.os.UserManagerCompat
import com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine
import com.pixel.intelligentsearch.core.search.UnifiedSearchCoordinator
import com.pixel.intelligentsearch.di.appEntryPoint
import androidx.core.net.toUri

class GlobalSearchProvider : ContentProvider() {

    companion object {
        private const val TAG = "GlobalSearchProvider"
        const val AUTHORITY = "com.pixel.intelligentsearch.globalsearch"
        val CONTENT_URI: Uri = "content://$AUTHORITY/search".toUri()
        private const val SEARCH_PATH = "search"
        private const val ICON_DRAWABLE_SUFFIX = "/drawable/ic_search_lens_expressive"
        private val IGNORED_SEGMENTS = setOf(SEARCH_PATH.lowercase(), "search_suggest_query")
        private val SUGGEST_COLUMNS = arrayOf(
            BaseColumns._ID,
            SearchManager.SUGGEST_COLUMN_TEXT_1,
            SearchManager.SUGGEST_COLUMN_TEXT_2,
            SearchManager.SUGGEST_COLUMN_ICON_1,
            SearchManager.SUGGEST_COLUMN_INTENT_ACTION,
            SearchManager.SUGGEST_COLUMN_INTENT_DATA,
            SearchManager.SUGGEST_COLUMN_QUERY,
            SearchManager.SUGGEST_COLUMN_SHORTCUT_ID
        )

        /**
         * An app row's intent action, with the app's package as `package:` data and its launcher activity, when known,
         * after a `#`: Android's search builds the row's intent from just an action and data, which can't name another
         * app's screen, so the search opens it. A package can have two icons (Phone and Contacts), so the activity
         * says which; data with none, as rows saved by older versions have, opens the package's main screen.
         */
        const val ACTION_OPEN_APP = "com.pixel.intelligentsearch.action.OPEN_APP"

        /** The intent action and data of the app row for [activityName] in [packageName] (see [ACTION_OPEN_APP]). */
        fun appRowIntent(packageName: String, activityName: String? = null): Pair<String, String> =
            ACTION_OPEN_APP to Uri.fromParts("package", packageName, activityName?.takeIf { it.isNotEmpty() }).toString()
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val queryArgs = Bundle().apply {
            if (selection != null) putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            if (selectionArgs != null) putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
            if (sortOrder != null) putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
        }
        return query(uri, projection, queryArgs, null)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        queryArgs: Bundle?,
        cancellationSignal: CancellationSignal?
    ): Cursor {
        val cursor = MatrixCursor(SUGGEST_COLUMNS)

        if (cancellationSignal?.isCanceled == true) return cursor

        val rawCtx = context ?: return cursor
        // Never leak personal apps, contacts, or cached web suggestions while the device is locked or in Direct Boot.
        if (!UserManagerCompat.isUserUnlocked(rawCtx)) return cursor
        val keyguard = rawCtx.getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) return cursor

        val selectionArgs = queryArgs?.getStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS)
        val rawQuery = extractQueryTerm(uri, selectionArgs)
        val queryTerm = rawQuery.replace("\u0000", "").trim().take(128)
        if (queryTerm.isBlank()) return cursor

        val safeCtx = rawCtx.storageContext()
        val entryPoint = try {
            val appCtx = safeCtx.applicationContext ?: safeCtx
            appCtx.appEntryPoint
        } catch (e: Exception) {
            Log.w(TAG, "GlobalSearchProvider entry point unavailable: ${e.message}")
            null
        }
        val coordinator = entryPoint?.unifiedSearchCoordinator()
        val corpusIndexManager = entryPoint?.corpusIndexManager()
        val multiProfileManager = entryPoint?.multiProfileManager()
        val prefs = safeCtx.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        // The overlay's Search Sources switches apply here too.
        val appsOn = prefs?.get(SettingsManager.SEARCH_APPS) ?: true
        val contactsOn = prefs?.get(SettingsManager.SEARCH_CONTACTS) ?: false
        if (corpusIndexManager != null &&
            ((appsOn && !corpusIndexManager.isAppsReady.value) ||
                (contactsOn && !corpusIndexManager.isContactsReady.value))
        ) {
            corpusIndexManager.initialize()
        }
        val isPrivateSpaceLocked = multiProfileManager?.isPrivateSpaceLocked() == true

        var rowId = 1L

        val engine = prefs?.get(SettingsManager.SEARCH_ENGINE) ?: "Google"
        val customUrl = prefs?.get(SettingsManager.CUSTOM_SEARCH_ENGINE_URL) ?: ""
        // Apps the user hid in-app must not resurface through system global search.
        val hiddenApps = prefs?.get(SettingsManager.HIDDEN_APPS).orEmpty()
        val calculatorOn = prefs?.get(SettingsManager.SEARCH_CALCULATOR) ?: true
        val webOn = prefs?.get(SettingsManager.SEARCH_WEB) ?: true
        val me = Process.myUserHandle()

        val isTorEngine = com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(engine)
        val isCustomEngine = engine == com.pixel.intelligentsearch.core.security.NetworkPolicy.CUSTOM_ENGINE
        val providerName = when {
            isTorEngine -> "Tor"
            engine == "DuckDuckGo" -> "DuckDuckGo"
            engine == "Bing" -> "Bing"
            isCustomEngine -> "Web"
            else -> "Google"
        }

        val iconUri = "android.resource://${safeCtx.packageName}$ICON_DRAWABLE_SUFFIX"
        val searchSubtitle = "$providerName Search"

        fun buildWebSearchUrl(q: String): String {
            val encoded = Uri.encode(q)
            return when {
                isTorEngine -> "https://duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion/?q=$encoded"
                engine == "DuckDuckGo" -> "https://duckduckgo.com/?q=$encoded"
                engine == "Bing" -> "https://www.bing.com/search?q=$encoded"
                // An invalid or empty custom address falls back to Google rather than being opened.
                isCustomEngine -> com.pixel.intelligentsearch.core.security.CustomSearchUrl.build(customUrl, q)?.toString()
                    ?: "https://www.google.com/search?q=$encoded"
                else -> "https://www.google.com/search?q=$encoded"
            }
        }

        try {
            if (coordinator != null && cancellationSignal?.isCanceled != true) {
                // Validate caller contact permission BEFORE searching so unauthorized/disabled domains never run.
                val callingUid = android.os.Binder.getCallingUid()
                val myUid = Process.myUid()
                val isAuthorized = if (!contactsOn || safeCtx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    false
                } else if (callingUid == myUid || callingUid == Process.SYSTEM_UID) {
                    true
                } else {
                    val callPkg = try { callingPackage } catch (_: Exception) { null }
                    if (callPkg != null) {
                        androidx.core.content.PermissionChecker.checkCallingPermission(
                            safeCtx,
                            android.Manifest.permission.READ_CONTACTS,
                            callPkg
                        ) == androidx.core.content.PermissionChecker.PERMISSION_GRANTED
                    } else {
                        safeCtx.checkCallingPermission(android.Manifest.permission.READ_CONTACTS) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                    }
                }

                // 1. Math calculation result if allowed (its row searches the web, so skip for Tor or with Web/Calc off)
                val mathResult = if (!isTorEngine && calculatorOn && webOn) {
                    coordinator.evaluateMathSync(queryTerm)
                } else {
                    null
                }
                mathResult?.let { math ->
                    val display = when (math) {
                        is MathematicalExpressionEngine.MathEvaluationResult.Computation -> math.formattedResult
                        is MathematicalExpressionEngine.MathEvaluationResult.UnitConversion -> math.formatted
                        is MathematicalExpressionEngine.MathEvaluationResult.Bitwise -> "${math.decimalValue} (${math.hexValue})"
                    }
                    cursor.addRow(arrayOf<Any?>(
                        rowId++,
                        display,
                        "Calculation = $display",
                        iconUri,
                        Intent.ACTION_VIEW,
                        buildWebSearchUrl(display),
                        display,
                        "math:$display"
                    ))
                }

                val results = if (appsOn || isAuthorized) {
                    coordinator.searchResultsOnlySync(
                        rawQuery = queryTerm,
                        includeApps = appsOn,
                        includeContacts = isAuthorized,
                        includeFiles = false
                    )
                } else {
                    UnifiedSearchCoordinator.UnifiedSearchResults(query = queryTerm)
                }

                // 2. Apps - In-memory intent synthesis
                for (app in results.apps) {
                    if (cancellationSignal?.isCanceled == true) break
                    if (!appsOn) break
                    if (app.userHandle != null && app.userHandle != me) continue
                    if (app.packageName in hiddenApps) continue
                    if ((app.isPrivateProfile || app.profileType == ProfileType.PRIVATE) && isPrivateSpaceLocked) continue
                    // An "intent:" link as VIEW data opened nothing: no app views such a link.
                    val (openAction, openData) = appRowIntent(app.packageName, app.activityName)

                    cursor.addRow(arrayOf<Any?>(
                        rowId++,
                        app.name,
                        "Application",
                        iconUri,
                        openAction,
                        openData,
                        app.name,
                        // Each icon its own shortcut: one per package let Contacts stand in for Phone.
                        if (app.activityName.isNullOrEmpty()) "app:${app.packageName}" else "app:${app.packageName}/${app.activityName}"
                    ))
                }

                // 3. Contacts (Strict caller validation preventing unauthorized contact leakage)
                if (isAuthorized) {
                    for (contact in results.contacts) {
                        if (cancellationSignal?.isCanceled == true) break
                        cursor.addRow(arrayOf<Any?>(
                            rowId++,
                            contact.name,
                            contact.detail.ifBlank { "Contact" },
                            iconUri,
                            Intent.ACTION_VIEW,
                            // The system parses this as a link: an encoded number keeps a '#' and what follows it.
                            contact.lookupUri.ifBlank { Uri.fromParts("tel", contact.phoneNumber, null).toString() },
                            contact.name,
                            "contact:${contact.lookupUri.ifBlank { contact.phoneNumber.ifBlank { contact.name } }.hashCode()}"
                        ))
                    }
                }
            }

            // 5. Dynamic Autocomplete Suggestions
            val suggestions = if (prefs == null || !com.pixel.intelligentsearch.core.security.NetworkPolicy.webSuggestionsAllowed(prefs)) {
                emptyList()
            } else {
                WebSearchProvider.getCachedSuggestions(queryTerm, engine)?.map { it.query } ?: emptyList()
            }
            for (suggestion in suggestions.take(5)) {
                val suggestUrl = buildWebSearchUrl(suggestion)
                cursor.addRow(arrayOf<Any?>(
                    rowId++,
                    suggestion,
                    searchSubtitle,
                    iconUri,
                    Intent.ACTION_VIEW,
                    suggestUrl,
                    suggestion,
                    "suggest:${suggestion.hashCode()}"
                ))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error generating search suggestions in GlobalSearchProvider", e)
        }

        // 6. Web Search Fallback Row (always present, except for Tor: a suggestion row opens in the default browser,
        // which must never be handed an onion address).
        if (isTorEngine || !webOn) return cursor
        val searchUrl = buildWebSearchUrl(queryTerm)
        val encodedQuery = Uri.encode(queryTerm)
        cursor.addRow(arrayOf<Any?>(
            rowId++,
            "Search $providerName for '$queryTerm'",
            searchSubtitle,
            iconUri,
            Intent.ACTION_VIEW,
            searchUrl,
            queryTerm,
            "web:$encodedQuery"
        ))

        return cursor
    }

    private fun extractQueryTerm(uri: Uri, selectionArgs: Array<out String>?): String {
        // Check selectionArgs first (standard system QuickSearchBox convention)
        selectionArgs?.firstOrNull()?.let { if (it.isNotBlank()) return it.trim() }

        // Check query parameter
        uri.getQueryParameter("q")?.let { if (it.isNotBlank()) return it.trim() }
        uri.getQueryParameter(SearchManager.SUGGEST_COLUMN_QUERY)?.let { if (it.isNotBlank()) return it.trim() }

        // Fallback to path segment only if not matching root SEARCH_PATH or standard suggestion subpaths
        val lastSegment = uri.lastPathSegment ?: ""
        return if (lastSegment.lowercase() in IGNORED_SEGMENTS) "" else lastSegment.trim()
    }

    override fun getType(uri: Uri): String {
        return "vnd.android.cursor.dir/vnd.com.pixel.intelligentsearch.search"
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
