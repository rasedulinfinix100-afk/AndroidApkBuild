package com.websitebuilder.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Environment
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
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import android.util.Base64

class MainActivity : Activity() {
    // Read-only identity marker for the website. It exposes no privileged native operations.
    class RRGD888WebBridge {
        @JavascriptInterface
        fun getAppMarker(): String = "RRGD888_ANDROID_APP_V1"
    }

    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private lateinit var loading: LinearLayout
    private lateinit var progress: ProgressBar
    private var startUrl = ""
    private var allowBack = true
    private var allowDownloads = true
    private var loaded = false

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
        buildLayout()
        if (savedInstanceState != null && webView.restoreState(savedInstanceState) != null) {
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

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildLayout() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(245, 247, 250)) }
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
            addJavascriptInterface(RRGD888WebBridge(), "RRGD888Android")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    this@MainActivity.progress.progress = newProgress
                    if (newProgress >= 100) {
                        loaded = true
                        webView.visibility = View.VISIBLE
                        loading.visibility = View.GONE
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
                    loaded = false
                    webView.visibility = View.INVISIBLE
                    loading.visibility = View.VISIBLE
                    this@MainActivity.progress.progress = 0
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (this@MainActivity.progress.progress >= 100) {
                        loaded = true
                        webView.visibility = View.VISIBLE
                        loading.visibility = View.GONE
                    }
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
        loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Color.WHITE)
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        val title = TextView(this).apply {
            text = "Loading your website"
            textSize = 18f
            setTextColor(Color.rgb(35, 45, 60))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 18)
        }
        val subtitle = TextView(this).apply {
            text = "Please wait…"
            textSize = 13f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 0)
        }
        loading.addView(title, LinearLayout.LayoutParams(-1, -2))
        loading.addView(progress, LinearLayout.LayoutParams(-1, 8).apply { setMargins(24, 0, 24, 0) })
        loading.addView(subtitle, LinearLayout.LayoutParams(-1, -2))
        root.addView(loading, FrameLayout.LayoutParams(-1, -1))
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
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}
