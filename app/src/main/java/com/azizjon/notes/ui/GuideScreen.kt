package com.azizjon.notes.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.MutableContextWrapper
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.ConsoleMessage
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.azizjon.notes.BuildConfig
import com.azizjon.notes.life.Pages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayInputStream

/**
 * A phone page of the repo, such as a cooking guide (`cooking/guides/<dish>.html`): an ingredient
 * checklist, a picture for each step, and timers. The page is shown as it is, in a WebView that
 * reaches nothing but the page: no network, no files, no other pages. While a timer runs, the app
 * keeps the screen on, and when one ends it vibrates ([GuidePage]); the page beeps by itself.
 * The page lives through a turn of the phone or a change of theme, timers and ticks included
 * ([GuideHolder]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuideScreen(viewModel: NotesViewModel, path: String, darkTheme: Boolean, onBack: () -> Unit) {
    val holder: GuideHolder = viewModel()
    var html by remember(path) { mutableStateOf<String?>(null) }
    var missing by rememberSaveable(path) { mutableStateOf(false) }
    var confirmLeave by rememberSaveable(path) { mutableStateOf(false) }
    val timerRunning by holder.timerRunning.collectAsStateWithLifecycle()
    val stopped by holder.stopped.collectAsStateWithLifecycle()

    LaunchedEffect(path) {
        val text = viewModel.load(path)
        if (text == null) missing = true else html = text
    }

    // While a timer runs (the page holds its wake lock), the screen stays on: the window's own flag.
    // A view's keepScreenOn was not reliable here (checked on an emulator): set on the WebView it
    // never reached the window, and set on the root view it stayed on the window after a timer ended
    // while the app was in the background, even once the guide was closed.
    val window = LocalContext.current.findActivity()?.window
    DisposableEffect(window, timerRunning) {
        if (timerRunning) window?.addFlags(KEEP_SCREEN_ON) else window?.clearFlags(KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(KEEP_SCREEN_ON) }
    }

    fun leave() {
        if (timerRunning) confirmLeave = true else onBack()
    }
    BackHandler { leave() }

    val background = MaterialTheme.colorScheme.background.toArgb()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(html?.let { Pages.title(path, it) } ?: path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = ::leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        val page = html
        when {
            missing -> Message("This file is not on the phone: $path", Modifier.padding(padding))
            stopped -> Message("The page stopped. Go back and open it again.", Modifier.padding(padding))
            page == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            // A new theme asks the holder again, which gives the kept page a context in that theme.
            else -> key(darkTheme) {
                AndroidView(
                    factory = { context -> holder.view(context, page, darkTheme, background) },
                    onRelease = { view -> (view.parent as? ViewGroup)?.removeView(view) },
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("A timer is running") },
            text = { Text("If you leave this guide, its timers stop.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    onBack()
                }) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay") } },
        )
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Keeps the open page's WebView, so that turning the phone, which makes the screen anew, or a change
 * of theme keeps its running timers and ticked boxes. The WebView's context is swapped for each new
 * screen; leaving the guide destroys it.
 */
class GuideHolder : ViewModel() {
    private var webView: WebView? = null
    private var darkTheme: Boolean? = null

    private val _timerRunning = MutableStateFlow(false)
    /** True while the page asks to keep the screen on, which it does while a timer runs. */
    val timerRunning: StateFlow<Boolean> = _timerRunning.asStateFlow()

    private val _stopped = MutableStateFlow(false)
    /** True once the page's renderer has died; the page has to be opened again. */
    val stopped: StateFlow<Boolean> = _stopped.asStateFlow()

    /**
     * The page's WebView for a new screen: at first a new one, then the one kept, in the screen's
     * new context. A change of theme (Android's dark mode can switch on a schedule, say while he
     * cooks) keeps the page too, with its running timers and ticks.
     */
    fun view(context: Context, html: String, darkTheme: Boolean, background: Int): WebView {
        webView?.let { kept ->
            (kept.parent as? ViewGroup)?.removeView(kept)
            // The new context's theme turns the page light or dark in place (checked on an emulator).
            (kept.context as MutableContextWrapper).baseContext = themed(context, darkTheme)
            if (this.darkTheme != darkTheme) {
                this.darkTheme = darkTheme
                kept.setBackgroundColor(background)
            }
            return kept
        }
        return newWebView(context, darkTheme, background).also {
            webView = it
            this.darkTheme = darkTheme
            it.loadDataWithBaseURL(null, GuidePage.prepare(html), "text/html", "utf-8", null)
        }
    }

    override fun onCleared() {
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
    }

    /** A context whose theme tells the WebView to show the page light or dark (its `prefers-color-scheme`). */
    private fun themed(context: Context, darkTheme: Boolean): Context = ContextThemeWrapper(
        context,
        if (darkTheme) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar,
    )

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(context: Context, darkTheme: Boolean, background: Int): WebView {
        // Debug builds only: lets the PC's Chrome look into the page while it is checked on an emulator.
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        val view = WebView(MutableContextWrapper(themed(context, darkTheme)))
        view.setBackgroundColor(background)
        view.settings.apply {
            javaScriptEnabled = true // the timers
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            safeBrowsingEnabled = false // nothing is fetched, so nothing to check, and no calls to Google
        }
        view.webViewClient = LockedClient {
            // The client has taken the dead view off the screen and destroyed it.
            if (webView === view) webView = null
            _timerRunning.value = false
            _stopped.value = true
        }
        view.webChromeClient = LockedChromeClient()
        view.addJavascriptInterface(GuideBridge(context.applicationContext) { on -> _timerRunning.value = on }, GuidePage.BRIDGE)
        return view
    }
}

/**
 * What the page may ask of the app ([GuidePage.SCRIPT]): to keep the screen on while a timer runs,
 * and to vibrate when one ends. Called on the WebView's own thread.
 */
class GuideBridge(context: Context, private val onKeepScreenOn: (Boolean) -> Unit) {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }

    @JavascriptInterface
    fun keepScreenOn(on: Boolean) = onKeepScreenOn(on)

    /** [pattern] is the page's, such as "400,200,400" (on, off, on, in milliseconds); "0" stops a vibration. */
    @JavascriptInterface
    fun vibrate(pattern: String) {
        val vibrator = vibrator?.takeIf { it.hasVibrator() } ?: return
        val timings = GuidePage.vibrationTimings(pattern) ?: return vibrator.cancel()
        val effect = VibrationEffect.createWaveform(timings, -1)
        // An alarm, as a kitchen timer is: it vibrates even while touch vibrations are off.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }
}

/** Lets the page load nothing and go nowhere: it is shown as it is, from the phone's copy of the repo. */
private class LockedClient(private val onStopped: () -> Unit) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

    // The page itself comes as a data: URL, which holds its own bytes; any other address would reach
    // the network or a file, so it gets an empty "403 Blocked".
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
        if (request.url.scheme?.lowercase() in INLINE_SCHEMES) {
            null
        } else {
            WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

    private companion object {
        val INLINE_SCHEMES = setOf("data", "about")
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        // Without this, the whole app would close with the page's renderer.
        Log.w(TAG, "The page's renderer stopped (crashed: ${detail.didCrash()})")
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
        onStopped()
        return true
    }
}

/** Turns down whatever the page asks for beyond showing itself: the camera, the microphone, location. */
private class LockedChromeClient : WebChromeClient() {
    override fun onPermissionRequest(request: PermissionRequest) = request.deny()

    override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
        callback?.invoke(origin, false, false)
    }

    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
        if (BuildConfig.DEBUG) Log.d(TAG, "${message.messageLevel()}: ${message.message()} (line ${message.lineNumber()})")
        return true
    }
}

private const val TAG = "Guide"
private const val KEEP_SCREEN_ON = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

/** The activity this context belongs to, through any wrappers. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
