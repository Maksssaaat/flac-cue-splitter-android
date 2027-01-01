package com.flaccuesplitter.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.flaccuesplitter.cue.ConflictStrategy
import com.flaccuesplitter.cue.CueEncoding
import com.flaccuesplitter.cue.OutputFileNameFormatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "flac_cue_splitter_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val TEMPLATE = stringPreferencesKey("filename_template")
        val COMPRESSION = intPreferencesKey("compression_level")
        val INCLUDE_PREGAP = booleanPreferencesKey("include_pregap_in_previous")
        val PRESERVE_HTOA = booleanPreferencesKey("preserve_htoa")
        val CONFLICT = stringPreferencesKey("conflict_strategy")
        val ENCODING = stringPreferencesKey("default_encoding")
        val LAST_FOLDER = stringPreferencesKey("last_folder_uri")
        val OUTPUT_FOLDER = stringPreferencesKey("output_folder_uri")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    val settings: Flow<SplitterSettings> = context.dataStore.data.map { prefs ->
        SplitterSettings(
            fileNameTemplate = prefs[Keys.TEMPLATE] ?: OutputFileNameFormatter.DEFAULT_TEMPLATE,
            compressionLevel = (prefs[Keys.COMPRESSION] ?: 5).coerceIn(0, 8),
            includePregapInPrevious = prefs[Keys.INCLUDE_PREGAP] ?: true,
            preserveHtoa = prefs[Keys.PRESERVE_HTOA] ?: true,
            conflictStrategy = prefs[Keys.CONFLICT]
                ?.let { raw -> ConflictStrategy.entries.firstOrNull { it.name == raw } }
                ?: ConflictStrategy.RENAME,
            defaultEncoding = prefs[Keys.ENCODING]
                ?.let { raw -> CueEncoding.entries.firstOrNull { it.name == raw } }
                ?: CueEncoding.AUTO,
            lastFolderUri = prefs[Keys.LAST_FOLDER],
            outputFolderUri = prefs[Keys.OUTPUT_FOLDER],
            themeMode = prefs[Keys.THEME_MODE]
                ?.let { raw -> ThemeMode.entries.firstOrNull { it.name == raw } }
                ?: ThemeMode.SYSTEM,
        )
    }

    suspend fun current(): SplitterSettings = settings.first()

    suspend fun update(transform: (SplitterSettings) -> SplitterSettings) {
        context.dataStore.edit { prefs ->
            val current = SplitterSettings(
                fileNameTemplate = prefs[Keys.TEMPLATE] ?: OutputFileNameFormatter.DEFAULT_TEMPLATE,
                compressionLevel = (prefs[Keys.COMPRESSION] ?: 5).coerceIn(0, 8),
                includePregapInPrevious = prefs[Keys.INCLUDE_PREGAP] ?: true,
                preserveHtoa = prefs[Keys.PRESERVE_HTOA] ?: true,
                conflictStrategy = prefs[Keys.CONFLICT]
                    ?.let { raw -> ConflictStrategy.entries.firstOrNull { it.name == raw } }
                    ?: ConflictStrategy.RENAME,
                defaultEncoding = prefs[Keys.ENCODING]
                    ?.let { raw -> CueEncoding.entries.firstOrNull { it.name == raw } }
                    ?: CueEncoding.AUTO,
                lastFolderUri = prefs[Keys.LAST_FOLDER],
                outputFolderUri = prefs[Keys.OUTPUT_FOLDER],
                themeMode = prefs[Keys.THEME_MODE]
                    ?.let { raw -> ThemeMode.entries.firstOrNull { it.name == raw } }
                    ?: ThemeMode.SYSTEM,
            )
            val next = transform(current)
            prefs[Keys.TEMPLATE] = next.fileNameTemplate
            prefs[Keys.COMPRESSION] = next.compressionLevel.coerceIn(0, 8)
            prefs[Keys.INCLUDE_PREGAP] = next.includePregapInPrevious
            prefs[Keys.PRESERVE_HTOA] = next.preserveHtoa
            prefs[Keys.CONFLICT] = next.conflictStrategy.name
            prefs[Keys.ENCODING] = next.defaultEncoding.name
            if (next.lastFolderUri != null) prefs[Keys.LAST_FOLDER] = next.lastFolderUri else prefs.remove(Keys.LAST_FOLDER)
            if (next.outputFolderUri != null) prefs[Keys.OUTPUT_FOLDER] = next.outputFolderUri else prefs.remove(Keys.OUTPUT_FOLDER)
            prefs[Keys.THEME_MODE] = next.themeMode.name
        }
    }
}
