package com.foreverjukebox.app

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.net.CleartextPolicy
import com.foreverjukebox.app.ui.ForeverJukeboxApp
import com.foreverjukebox.app.ui.MainViewModel
import com.foreverjukebox.app.ui.sharedTextCarriesLink
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var lastBackPressMs: Long = 0
    private val permissionPromptOpen = MutableStateFlow(false)
    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> permissionPromptOpen.value = false }

    // An empty result means the system dropped the request, so the next check asks again.
    private val requestLocalNetwork = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionPromptOpen.value = false
        if (result.isEmpty()) localNetworkAskedFor = null
    }
    private var localNetworkAskedFor: String? = null
    private var sessionListener: SessionManagerListener<CastSession>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ProcessExitDiagnostics.logPreviousExitOnce(this)
        localNetworkAskedFor = savedInstanceState?.getString(STATE_LOCAL_NETWORK_ASKED_FOR)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.probeWhileServerDown() }
                launch {
                    viewModel.state.map { it.appMode to it.baseUrl }.distinctUntilChanged()
                        .collectLatest { (mode, url) -> requestLocalNetworkIfNeeded(mode, url) }
                }
                viewModel.state.collect { state ->
                    // Register the Cast session listener whenever the current mode can cast — Server
                    // with a resolved receiver, or Local with the relay configured. (Previously this
                    // was Server-only, which left Local/Play-flavor casting with no session driver.)
                    syncCastSessionListener(state.castEnabled)
                }
            }
        }
        // A configuration change or a restore after process death replays onCreate with the
        // launching intent, so its link, tab request and share are only read on a genuinely new
        // instance; replaying the link would reload its track over whatever is playing.
        if (savedInstanceState == null) {
            viewModel.handleDeepLink(intent?.data)
            if (intent.getBooleanExtra(EXTRA_OPEN_LISTEN_TAB, false)) {
                viewModel.openListenTab()
            }
            handleShareIntent(intent)
        }
        // Asked once per launch; a recreated activity receives the pending answer.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && savedInstanceState == null) {
            permissionPromptOpen.value = true
            requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!viewModel.navigateBack()) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastBackPressMs < EXIT_CONFIRM_WINDOW_MS) {
                            viewModel.prepareForExit()
                            finishAffinity()
                        } else {
                            lastBackPressMs = now
                            Toast.makeText(
                                this@MainActivity,
                                R.string.toast_tap_back_to_exit,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        )
        setContent {
            ForeverJukeboxApp(viewModel)
        }
    }

    // Space toggles playback unless a text field takes it. Handled ahead of the view tree,
    // where the control with keyboard focus would consume the key as a click.
    // androidx.core marks its own override as restricted; an Activity may still override it.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val space = event.keyCode == KeyEvent.KEYCODE_SPACE
        if (!space || getSystemService(InputMethodManager::class.java).isAcceptingText) {
            return super.dispatchKeyEvent(event)
        }
        val released = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        if (released && event.hasNoModifiers()) viewModel.togglePlayback()
        return true
    }

    // On API 37+ a server on the local network is unreachable until the user grants this.
    private suspend fun requestLocalNetworkIfNeeded(mode: AppMode?, url: String) {
        if (Build.VERSION.SDK_INT < LOCAL_NETWORK_API || mode != AppMode.Server) return
        val permission = android.Manifest.permission.ACCESS_LOCAL_NETWORK
        val granted = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (granted || url == localNetworkAskedFor) return
        val host = runCatching { java.net.URI(url.trim()).host }.getOrNull() ?: return
        // A public-looking name can resolve to a LAN address. DNS needs no permission.
        val local = CleartextPolicy.isKnownLocalHost(host) || withContext(Dispatchers.IO) {
            runCatching { InetAddress.getAllByName(host).any(CleartextPolicy::isPrivateAddress) }
                .getOrDefault(false)
        }
        if (!local) return
        // The system drops a request made while another prompt is open.
        permissionPromptOpen.first { !it }
        permissionPromptOpen.value = true
        localNetworkAskedFor = url
        requestLocalNetwork.launch(arrayOf(permission))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_LOCAL_NETWORK_ASKED_FOR, localNetworkAskedFor)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        viewModel.handleDeepLink(intent.data)
        if (intent.getBooleanExtra(EXTRA_OPEN_LISTEN_TAB, false)) {
            viewModel.openListenTab()
        }
        handleShareIntent(intent)
    }

    /**
     * Hands share-sheet content to the view model. The ACTION_SEND filters ship only in the
     * server-mode flavor; the build-config guard keeps a local-only build inert even against an
     * explicit send aimed at it, which no manifest filter can prevent.
     */
    private fun handleShareIntent(intent: Intent?) {
        if (!BuildConfig.SERVER_MODE_AVAILABLE) return
        if (intent?.action != Intent.ACTION_SEND) return
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val audioUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        // Text and a stream attachment arrive together in both directions: a link share attaches
        // preview artwork, and a file share captions itself. The link decides which is the payload,
        // and only a text-typed share can carry one.
        val textShare = intent.type?.startsWith("text/") == true &&
            sharedTextCarriesLink(sharedText, sharedSubject)
        if (audioUri != null && !textShare) {
            viewModel.handleSharedAudio(audioUri)
            return
        }
        viewModel.handleSharedText(
            sharedText = sharedText,
            sharedSubject = sharedSubject
        )
    }

    override fun onStart() {
        super.onStart()
        viewModel.onHostStarted()
    }

    override fun onDestroy() {
        syncCastSessionListener(
            enable = false,
            clearCastState = !isChangingConfigurations
        )
        super.onDestroy()
    }

    private fun syncCastSessionListener(enable: Boolean, clearCastState: Boolean = true) {
        if (!enable) {
            sessionListener?.let { listener ->
                runCatching {
                    CastContext.getSharedInstance(this)
                        .sessionManager
                        .removeSessionManagerListener(listener, CastSession::class.java)
                }
            }
            sessionListener = null
            if (clearCastState) {
                viewModel.setCastingConnected(false)
            }
            return
        }

        if (sessionListener != null) {
            return
        }

        val castContext = runCatching { CastContext.getSharedInstance(this) }.getOrNull()
            ?: return
        val listener = object : SessionManagerListener<CastSession> {
            override fun onSessionStarted(session: CastSession, sessionId: String) {
                viewModel.setCastingConnected(true, session.castDevice?.friendlyName)
                viewModel.requestCastStatus()
            }

            override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
                viewModel.setCastingConnected(true, session.castDevice?.friendlyName)
                viewModel.requestCastStatus()
            }

            override fun onSessionEnded(session: CastSession, error: Int) {
                viewModel.setCastingConnected(false)
            }

            override fun onSessionStarting(session: CastSession) = Unit
            override fun onSessionStartFailed(session: CastSession, error: Int) = Unit
            override fun onSessionEnding(session: CastSession) = Unit
            override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
            override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
            override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
        }
        castContext.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
        sessionListener = listener

        castContext.sessionManager.currentCastSession?.let { session ->
            viewModel.setCastingConnected(true, session.castDevice?.friendlyName)
            viewModel.requestCastStatus()
        }
    }

    companion object {
        const val EXTRA_OPEN_LISTEN_TAB = "com.foreverjukebox.app.open_listen_tab"
        private const val EXIT_CONFIRM_WINDOW_MS = 2000L
        private const val LOCAL_NETWORK_API = 37
        private const val STATE_LOCAL_NETWORK_ASKED_FOR = "localNetworkAskedFor"
    }
}
