package com.websitebuilder.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import android.util.Base64

class MainActivity : Activity() {
    // Read-only identity marker for the website. It exposes no privileged native operations.
    inner class RRGD888WebBridge {
        @JavascriptInterface
        fun getAppMarker(): String = "RRGD888_ANDROID_APP_V1"

        @JavascriptInterface
        fun showOfflineDialog() {
            runOnUiThread {
                if (!isFinishing) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("CHECK INTERNET CONNECTION")
                        .setMessage("Please connect to the internet to use this feature.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private lateinit var loading: FrameLayout
    private lateinit var offlinePanel: FrameLayout
    private lateinit var nativeOfflineNotice: TextView
    private lateinit var connectivityManager: ConnectivityManager
    private var lastPageUrl = ""
    private lateinit var connectionMessage: TextView
    private lateinit var progress: ProgressBar
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loadStartedAt = 0L
    private var pageFinished = false
    private var progressComplete = false
    private var startUrl = ""
    private var allowBack = true
    private var allowDownloads = true
    private val appPrefs by lazy { getSharedPreferences("app_state", Context.MODE_PRIVATE) }
    private var offlineCachedMode = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) {
            mainHandler.postDelayed({
                if (!hasValidatedInternet() && ::nativeOfflineNotice.isInitialized) {
                    showNativeOfflineNotice()
                }
            }, 700L)
        }

        override fun onAvailable(network: Network) {
            mainHandler.post {
                if (hasValidatedInternet()) {
                    hideNativeOfflineNotice()
                    if (::offlinePanel.isInitialized && offlinePanel.visibility == View.VISIBLE) retryPage()
                }
            }
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            mainHandler.post {
                if (hasValidatedInternet()) hideNativeOfflineNotice()
                else showNativeOfflineNotice()
            }
        }
    }

    private fun showNativeOfflineNotice() {
        if (!::nativeOfflineNotice.isInitialized || isFinishing) return
        nativeOfflineNotice.visibility = View.VISIBLE
        // The Android app owns the offline notice; suppress the website's browser-style bar.
        if (::webView.isInitialized) {
            webView.evaluateJavascript(
                "(function(){var s=document.getElementById('rrgd-native-offline-style');if(!s){s=document.createElement('style');s.id='rrgd-native-offline-style';s.textContent='#casino-offline-notice{display:none!important}';(document.head||document.documentElement).appendChild(s);}})();",
                null
            )
        }
    }

    private fun hideNativeOfflineNotice() {
        if (::nativeOfflineNotice.isInitialized) nativeOfflineNotice.visibility = View.GONE
    }

    private fun registerNetworkCallback() {
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
        } catch (_: Exception) { }
        if (!hasValidatedInternet() && appPrefs.getBoolean("home_loaded_once", false)) {
            showNativeOfflineNotice()
        }
    }

    private val connectionWatcher = object : Runnable {
        override fun run() {
            if (!::offlinePanel.isInitialized || offlinePanel.visibility != View.VISIBLE) return
            if (hasValidatedInternet()) {
                retryPage()
            } else {
                mainHandler.postDelayed(this, 2_500L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!readConfig()) return
        if (intent != null) title = getString(resources.getIdentifier("app_name", "string", packageName))
        if (readFullscreen()) {
            window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN)
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
        offlineCachedMode = !hasValidatedInternet() && appPrefs.getBoolean("home_loaded_once", false)
        buildLayout()
        registerNetworkCallback()
        if (!hasValidatedInternet() && !appPrefs.getBoolean("home_loaded_once", false)) {
            showOffline()
        } else if (savedInstanceState != null && webView.restoreState(savedInstanceState) != null) {
            // Restored WebView session.
        } else {
            webView.loadUrl(startUrl)
        }
    }

    private fun readConfig(): Boolean {
        return try {
            val config = assets.open("build-config.json").bufferedReader().use { JSONObject(it.readText()) }
            val encoded = config.optString("website_url")
            startUrl = try { String(Base64.decode(encoded, Base64.DEFAULT)) } catch (_: Exception) { encoded }
            val uri = Uri.parse(startUrl)
            require(uri.scheme == "https" && !uri.host.isNullOrBlank())
            val features = config.optJSONObject("features")
            allowBack = features?.optBoolean("back_button", true) ?: true
            allowDownloads = features?.optBoolean("download", true) ?: true
            fullscreen = features?.optBoolean("fullscreen", false) ?: false
            true
        } catch (_: Exception) {
            Toast.makeText(this, "App configuration is missing or invalid.", Toast.LENGTH_LONG).show()
            finish()
            false
        }
    }

    private var fullscreen = false
    private fun readFullscreen() = fullscreen

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun hasValidatedInternet(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun beginLoading() {
        pageFinished = false
        progressComplete = false
        loadStartedAt = System.currentTimeMillis()
        connectionMessage.visibility = View.GONE
        offlinePanel.visibility = View.GONE
        loading.visibility = View.VISIBLE
        mainHandler.removeCallbacks(connectionWatcher)
    }

    private fun showOffline() {
        mainHandler.removeCallbacks(connectionWatcher)
        loading.visibility = View.GONE
        webView.visibility = View.INVISIBLE
        offlinePanel.visibility = View.VISIBLE
        mainHandler.postDelayed(connectionWatcher, 2_500L)
    }

    private fun retryPage() {
        mainHandler.removeCallbacks(connectionWatcher)
        offlinePanel.visibility = View.GONE
        loading.visibility = View.VISIBLE
        webView.visibility = View.INVISIBLE
        offlineCachedMode = false
        webView.settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
        val target = lastPageUrl.ifBlank { startUrl }
        webView.loadUrl(target)
    }

    private fun injectOfflineClickGuard() {
        val script = """
            (function () {
              if (window.__rrOfflineGuardInstalled) return;
              window.__rrOfflineGuardInstalled = true;
              document.addEventListener('click', function (event) {
                var target = event.target && event.target.closest
                  ? event.target.closest('a,button,[role="button"],input[type="button"],input[type="submit"]')
                  : null;
                if (target) {
                  event.preventDefault();
                  event.stopPropagation();
                  if (window.RRGD888Android) window.RRGD888Android.showOfflineDialog();
                }
              }, true);
              document.addEventListener('submit', function (event) {
                event.preventDefault();
                event.stopPropagation();
                if (window.RRGD888Android) window.RRGD888Android.showOfflineDialog();
              }, true);
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private fun makeOfflinePanel() {
        val bg = Color.rgb(8, 5, 7)
        val red = Color.rgb(255, 23, 68)
        val gold = Color.rgb(255, 210, 28)
        offlinePanel = FrameLayout(this).apply {
            setBackgroundColor(bg)
            visibility = View.GONE
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(32))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(23, 3, 10), Color.rgb(40, 0, 10), Color.rgb(9, 4, 8))
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0x88FF1744.toInt())
            }
        }
        val icon = TextView(this).apply {
            text = "⌁"
            textSize = 58f
            gravity = Gravity.CENTER
            setTextColor(gold)
            typeface = Typeface.DEFAULT_BOLD
        }
        val title = TextView(this).apply {
            text = "NO INTERNET CONNECTION"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val description = TextView(this).apply {
            text = "Please check your internet connection and try again."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFD6C9CE.toInt())
            setPadding(0, dp(12), 0, dp(24))
        }
        val retry = TextView(this).apply {
            text = "↻   TRY AGAIN"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFF190B00.toInt())
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFFFFE52D.toInt(), 0xFFFFB000.toInt(), 0xFFFF8B00.toInt())
            ).apply { cornerRadius = dp(12).toFloat() }
            setPadding(dp(28), dp(14), dp(28), dp(14))
            setOnClickListener { if (hasValidatedInternet()) retryPage() }
        }
        val waiting = TextView(this).apply {
            text = "WAITING FOR NETWORK CONNECTION..."
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(0xFFBCB1B5.toInt())
            setPadding(0, dp(24), 0, 0)
        }
        content.addView(icon, LinearLayout.LayoutParams(-1, dp(76)))
        content.addView(title, LinearLayout.LayoutParams(-1, -2))
        content.addView(description, LinearLayout.LayoutParams(-1, -2))
        content.addView(retry, LinearLayout.LayoutParams(-1, dp(50)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            width = dp(190)
        })
        content.addView(waiting, LinearLayout.LayoutParams(-1, -2))
        offlinePanel.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            setMargins(dp(22), dp(22), dp(22), dp(22))
        })
        root.addView(offlinePanel, FrameLayout.LayoutParams(-1, -1))
    }

    private fun finishLoadingIfReady() {
        if (pageFinished && progressComplete) {
            mainHandler.removeCallbacks(connectionWatcher)
            loading.visibility = View.GONE
            webView.visibility = View.VISIBLE
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildLayout() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        webView = WebView(this).apply {
            visibility = View.INVISIBLE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.cacheMode = if (offlineCachedMode) android.webkit.WebSettings.LOAD_CACHE_ELSE_NETWORK else android.webkit.WebSettings.LOAD_DEFAULT
            addJavascriptInterface(RRGD888WebBridge(), "RRGD888Android")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 100) {
                        progressComplete = true
                        finishLoadingIfReady()
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    val host = uri.host ?: return true
                    val originalHost = Uri.parse(startUrl).host ?: return true
                    val internal = uri.scheme == "https" && (host == originalHost || host.endsWith(".$originalHost"))
                    if (internal) return false
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    } catch (_: Exception) {
                        Toast.makeText(this@MainActivity, "Cannot open this link.", Toast.LENGTH_SHORT).show()
                        true
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    if (!url.isNullOrBlank()) lastPageUrl = url
                    beginLoading()
                    webView.visibility = View.INVISIBLE
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) showOffline()
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    pageFinished = true
                    webView.evaluateJavascript(
                        "(function(){var s=document.getElementById('rrgd-native-offline-style');if(!s){s=document.createElement('style');s.id='rrgd-native-offline-style';s.textContent='#casino-offline-notice{display:none!important}';(document.head||document.documentElement).appendChild(s);}})();",
                        null
                    )
                    if (hasValidatedInternet()) {
                        appPrefs.edit().putBoolean("home_loaded_once", true).apply()
                    } else {
                        injectOfflineClickGuard()
                    }
                    finishLoadingIfReady()
                }
            }
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                if (!allowDownloads) {
                    Toast.makeText(this@MainActivity, "Downloads are disabled.", Toast.LENGTH_SHORT).show()
                } else {
                    try {
                        val request = DownloadManager.Request(Uri.parse(url))
                            .setMimeType(mimeType)
                            .addRequestHeader("User-Agent", userAgent)
                            .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                            .setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType))
                            .setDescription("Downloading file")
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, contentDisposition, mimeType))
                        (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                        Toast.makeText(this@MainActivity, "Download started.", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {
                        Toast.makeText(this@MainActivity, "Download failed.", Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))

        nativeOfflineNotice = TextView(this).apply {
            text = "NO INTERNET CONNECTION"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(25, 11, 0))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(255, 190, 0))
            }
            visibility = View.GONE
            elevation = dp(8).toFloat()
        }
        root.addView(
            nativeOfflineNotice,
            FrameLayout.LayoutParams(-1, -2, Gravity.TOP)
        )

        loading = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val splash = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val bitmap = assets.open("splash-screen.png").use { BitmapFactory.decodeStream(it) }
            setImageBitmap(bitmap)
            contentDescription = "RRGD888 splash screen"
        }
        loading.addView(splash, FrameLayout.LayoutParams(-1, -1))

        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.rgb(255, 190, 0))
        }
        loading.addView(
            spinner,
            FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER)
        )

        connectionMessage = TextView(this).apply {
            text = "Check Internet Connection"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(5f, 0f, 1f, Color.BLACK)
            visibility = View.GONE
        }
        loading.addView(
            connectionMessage,
            FrameLayout.LayoutParams(-1, dp(44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(16), 0, dp(16), dp(42))
            }
        )

        root.addView(loading, FrameLayout.LayoutParams(-1, -1))
        makeOfflinePanel()
        setContentView(root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Android 13")
    override fun onBackPressed() {
        if (allowBack && ::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Exit App?")
            .setMessage("Do you want to exit the app?")
            .setPositiveButton("Exit") { _, _ -> finish() }
            .setNegativeButton("Cancel", null)
            .setCancelable(true)
            .show()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(connectionWatcher)
        if (::connectivityManager.isInitialized) {
            try { connectivityManager.unregisterNetworkCallback(networkCallback) } catch (_: Exception) { }
        }
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}
