package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.data.settings.SettingKey
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pixel.intelligentsearch.core.backup.BackupManager
import com.pixel.intelligentsearch.core.bangs.SearchBang
import com.pixel.intelligentsearch.core.bangs.SearchBangManager
import com.pixel.intelligentsearch.core.data.HistoryDao
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.SettingsManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsManager: SettingsManager,
    private val historyDao: dagger.Lazy<HistoryDao>,
    private val bangManager: dagger.Lazy<SearchBangManager>,
    private val backupManager: dagger.Lazy<BackupManager>,
    private val strongBoxSecurityManager: dagger.Lazy<com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager>,
    private val corpusIndexManager: dagger.Lazy<com.pixel.intelligentsearch.core.search.CorpusIndexManager>,
    private val nativeAppPredictionProvider: dagger.Lazy<com.pixel.intelligentsearch.core.system.NativeAppPredictionProvider>? = null,
    private val selectionMemory: dagger.Lazy<com.pixel.intelligentsearch.core.search.SelectionMemory>? = null,
    private val searchCoordinator: dagger.Lazy<com.pixel.intelligentsearch.core.search.UnifiedSearchCoordinator>? = null
) : ViewModel() {

    constructor(
        settingsManager: SettingsManager,
        historyDao: HistoryDao,
        bangManager: SearchBangManager,
        backupManager: BackupManager,
        strongBoxSecurityManager: com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager,
        corpusIndexManager: com.pixel.intelligentsearch.core.search.CorpusIndexManager
    ) : this(
        settingsManager = settingsManager,
        historyDao = dagger.Lazy { historyDao },
        bangManager = dagger.Lazy { bangManager },
        backupManager = dagger.Lazy { backupManager },
        strongBoxSecurityManager = dagger.Lazy { strongBoxSecurityManager },
        corpusIndexManager = dagger.Lazy { corpusIndexManager },
        nativeAppPredictionProvider = null
    )

    val settingsState: StateFlow<IntelligentSearchSettings> = settingsManager.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = settingsManager.getInitialSettings()
        )

    val bangsFlow: StateFlow<List<SearchBang>> by lazy {
        bangManager.get().bangsFlow
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )
    }


    fun <T : Any> updateSetting(key: SettingKey<T>, value: T) {
        settingsManager.set(key, value)
        if (key == SettingsManager.SEARCH_CONTACTS && value == true) {
            corpusIndexManager.get().reindexContacts()
        }
    }

    fun reindexContacts() {
        corpusIndexManager.get().reindexContacts()
    }

    /** Clears what Clear All in search does: the searches, what was typed before each pick, and earlier calculations. */
    fun clearSearchHistory() {
        nativeAppPredictionProvider?.get()?.clearContextSignals()
        viewModelScope.launch(Dispatchers.IO) {
            // A write can fail (storage full, say); that must not take the app down.
            try {
                searchCoordinator?.get()?.calculatorMemory?.clear()
                historyDao.get().clearHistory()
                selectionMemory?.get()?.clearPicks()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.w("IntelligentSearch", "Failed to clear search history", e)
            }
        }
    }

    // --- Search Bangs Operations ---
    // Each user action is one manager call, so its writes can't interleave with another action's.
    fun saveBang(bang: SearchBang, replacing: SearchBang? = null) {
        viewModelScope.launch(Dispatchers.IO) { bangManager.get().saveBang(bang, replacing) }
    }

    fun removeBangs(bangs: List<SearchBang>) {
        viewModelScope.launch(Dispatchers.IO) { bangManager.get().removeBangs(bangs) }
    }

    fun restoreBuiltInBang(prefix: String) {
        viewModelScope.launch(Dispatchers.IO) { bangManager.get().restoreBuiltInBang(prefix) }
    }

    // --- Backup & Restore Operations ---
    // BackupManager does its work on IO; the callbacks run on the main thread (viewModelScope).
    fun exportBackup(
        uri: Uri,
        passphrase: String?,
        onSuccess: (com.pixel.intelligentsearch.core.backup.BackupManager.WrittenFor) -> Unit,
        cleanUp: () -> Unit = {},
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            backupManager.get().exportToFile(uri, passphrase)
                .onSuccess { onSuccess(it) }
                .onFailure {
                    // What a failed export leaves behind is cleared here, off the main thread, whatever became of
                    // the screen that asked for it.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching(cleanUp) }
                    onError(it.localizedMessage ?: "Couldn’t export the backup.")
                }
        }
    }

    fun importBackup(
        uri: Uri,
        passphrase: String?,
        onSuccess: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            backupManager.get().importFromFile(uri, passphrase)
                .onSuccess(onSuccess)
                .onFailure { onError(it.localizedMessage ?: "Couldn’t restore the backup.") }
        }
    }

    /** Restores a passkey backup with the key its passkey gave. */
    fun importBackupWithPasskeyKey(
        uri: Uri,
        key: javax.crypto.SecretKey,
        onSuccess: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            backupManager.get().importWithPasskeyKey(uri, key)
                .onSuccess(onSuccess)
                .onFailure { onError(it.localizedMessage ?: "Couldn’t restore the backup.") }
        }
    }

    /** What to say once a restore is done: that it is, and anything it left as it was. */
    fun restoredMessage(): String {
        val notes = backupManager.get().lastRestoreNotes
        return buildString {
            append("Settings restored.")
            if (notes.leftOff.isNotEmpty()) append(" Left off, turn on if you want: ${notes.leftOff.joinToString(", ")}.")
            if (notes.discoverFailed) append(" Discover couldn’t be restored.")
            if (notes.skippedSiteCards) append(" Website cards from another phone weren’t added.")
        }
    }

    fun inspectBackupEnvelope(uri: Uri): Result<com.pixel.intelligentsearch.core.backup.EncryptedBackupEnvelope> {
        return backupManager.get().inspectBackupEnvelope(uri)
    }

    fun savePassphraseToSecurityChip(passphrase: String): com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager.PassphraseSave {
        return strongBoxSecurityManager.get().savePassphrase(passphrase)
    }

    fun hasSavedPassphraseOnSecurityChip(): Boolean = strongBoxSecurityManager.get().hasSavedPassphrase()

    fun getSavedPassphraseFromSecurityChip(): String? {
        return strongBoxSecurityManager.get().getSavedPassphrase()
    }

    /** Deletes the saved passphrase and its Keystore key off the main thread (both are disk writes). */
    fun clearSavedPassphraseFromSecurityChip() {
        viewModelScope.launch(Dispatchers.IO) { strongBoxSecurityManager.get().clearSavedPassphrase() }
    }

    /** Deletes the saved passphrase off the main thread and reports whether prefs cleared cleanly. */
    suspend fun clearSavedPassphraseFromSecurityChipResult(): Boolean =
        withContext(Dispatchers.IO) { strongBoxSecurityManager.get().clearSavedPassphrase() }
}
