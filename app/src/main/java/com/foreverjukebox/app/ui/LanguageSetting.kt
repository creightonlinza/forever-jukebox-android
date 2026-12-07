package com.foreverjukebox.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.core.os.LocaleListCompat
import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.R
import java.util.Locale

// Each language shows its own name, so a user can find it from any current language.
private fun languageName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

@Composable
fun LanguageSetting() {
    val showOptions = remember { mutableStateOf(false) }
    val systemDefault = stringResource(R.string.settings_language_system)
    // An empty list means the app follows the device language.
    val current = AppCompatDelegate.getApplicationLocales()[0]?.language
    Text(stringResource(R.string.settings_language))
    PillDropdown(
        selected = current?.takeIf { it in BuildConfig.APP_LANGUAGE_TAGS }?.let(::languageName) ?: systemDefault,
        options = listOf<String?>(null) + BuildConfig.APP_LANGUAGE_TAGS,
        expanded = showOptions,
        optionLabel = { tag -> tag?.let(::languageName) ?: systemDefault }
    ) { tag ->
        AppCompatDelegate.setApplicationLocales(
            tag?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList()
        )
    }
}
