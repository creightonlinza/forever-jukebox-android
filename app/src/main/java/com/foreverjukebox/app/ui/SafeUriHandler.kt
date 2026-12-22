package com.foreverjukebox.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.UriHandler
import androidx.core.net.toUri
import com.foreverjukebox.app.AppLog
import com.foreverjukebox.app.R

// startActivity throws when no app handles the link or the default handler is not exported.
internal class SafeUriHandler(
    private val launch: (String) -> Unit,
    private val onFailure: (Throwable) -> Unit
) : UriHandler {
    override fun openUri(uri: String) {
        try {
            launch(uri)
        } catch (error: ActivityNotFoundException) {
            onFailure(error)
        } catch (error: SecurityException) {
            onFailure(error)
        }
    }
}

@Composable
internal fun rememberSafeUriHandler(): UriHandler {
    val context = LocalContext.current
    return remember(context) {
        SafeUriHandler(
            launch = { uri -> context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri())) },
            onFailure = { error ->
                AppLog.warn("SafeUriHandler", "No usable activity to open a link", error)
                Toast.makeText(context, R.string.common_link_open_failed, Toast.LENGTH_SHORT).show()
            }
        )
    }
}
