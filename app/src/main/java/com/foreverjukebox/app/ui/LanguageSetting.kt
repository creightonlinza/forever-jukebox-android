package com.foreverjukebox.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    var showOptions by remember { mutableStateOf(false) }
    val systemDefault = stringResource(R.string.settings_language_system)
    // An empty list means the app follows the device language.
    val current = AppCompatDelegate.getApplicationLocales()[0]?.language
    val options = listOf<String?>(null) + BuildConfig.APP_LANGUAGE_TAGS
    Text(stringResource(R.string.settings_language))
    Box {
        OutlinedButton(
            onClick = { showOptions = true },
            colors = pillOutlinedButtonColors(),
            border = pillButtonBorder(),
            shape = PillShape,
            contentPadding = SmallButtonPadding,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    current?.takeIf { it in BuildConfig.APP_LANGUAGE_TAGS }?.let(::languageName) ?: systemDefault,
                    modifier = Modifier.weight(1f)
                )
                Icon(imageVector = Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = showOptions, onDismissRequest = { showOptions = false }) {
            options.forEach { tag ->
                DropdownMenuItem(
                    text = { Text(tag?.let(::languageName) ?: systemDefault) },
                    onClick = {
                        showOptions = false
                        AppCompatDelegate.setApplicationLocales(
                            tag?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList()
                        )
                    }
                )
            }
        }
    }
}
