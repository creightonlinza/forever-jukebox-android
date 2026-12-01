package com.foreverjukebox.app.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.foreverjukebox.app.R

// Display text held in state and resolved at display time, so it follows a language change.
sealed interface UiText {
    // An arg may itself be a UiText; it resolves first.
    data class Res(@param:StringRes val id: Int, val args: List<Any>) : UiText {
        constructor(@StringRes id: Int, vararg args: Any) : this(id, args.toList())
    }

    data class Plural(@param:PluralsRes val id: Int, val count: Int) : UiText

    data class Raw(val text: String) : UiText
}

// The Resources format methods take Java varargs; the args are a few values per message.
@Suppress("SpreadOperator")
fun UiText.resolve(resources: Resources): String {
    fun List<Any>.resolved() = map { if (it is UiText) it.resolve(resources) else it }.toTypedArray()
    return when (this) {
        // Without args the text is not a format string, so a literal % stays as written.
        is UiText.Res -> if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args.resolved())
        is UiText.Plural -> resources.getQuantityString(id, count, count)
        is UiText.Raw -> text
    }
}

// Log form that is the same in every app language, so one failure groups into one Crashlytics issue.
fun UiText.logText(resources: Resources): String {
    fun List<Any>.logged() = if (isEmpty()) "" else joinToString(prefix = "(", postfix = ")") {
        if (it is UiText) it.logText(resources) else "$it"
    }
    return when (this) {
        is UiText.Res -> resources.getResourceEntryName(id) + args.logged()
        is UiText.Plural -> resources.getResourceEntryName(id) + "($count)"
        is UiText.Raw -> text
    }
}

fun UiText.resolve(context: Context): String = resolve(context.resources)

@Composable
@ReadOnlyComposable
fun UiText.resolve(): String = resolve(LocalResources.current)

@Composable
@ReadOnlyComposable
fun titleWithArtist(title: String, artist: String?): String =
    if (artist.isNullOrBlank()) title else stringResource(R.string.playback_title_artist, title, artist)

// API 33+ applies the in-app language to any context; below it, AppCompat holds it after an Activity starts.
fun Context.appLocaleContext(): Context {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return this
    val locales = AppCompatDelegate.getApplicationLocales()
    if (locales.isEmpty) return this
    val config = Configuration(resources.configuration)
    config.setLocales(LocaleList.forLanguageTags(locales.toLanguageTags()))
    return createConfigurationContext(config)
}
