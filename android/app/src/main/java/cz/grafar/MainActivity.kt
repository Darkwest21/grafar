package cz.grafar

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.os.Bundle
import android.view.WindowInsets
import android.widget.FrameLayout
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView

    inner class Bridge {
        @JavascriptInterface
        fun sync(json: String) {
            if (Data.saveConfig(this@MainActivity, json)) GrafarWidget.refreshAsync(this@MainActivity)
        }

        @JavascriptInterface
        fun versionCode(): Int = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionCode
        } catch (e: Exception) { 0 }

        @JavascriptInterface
        fun installUpdate(url: String) {
            if (!url.startsWith("https://github.com/Darkwest21/grafar/")) return
            runOnUiThread {
                if (!BuildConfig.SELF_UPDATE) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        jsMsg("Stahuje se v prohlížeči. Pak soubor otevři a dej Aktualizovat. Seznam a nastavení zůstanou.")
                    } catch (e: Exception) { jsMsg("Nepodařilo se otevřít prohlížeč.") }
                } else if (!Updater.canInstall(this@MainActivity)) {
                    jsMsg("Povol Grafáři instalaci aktualizací (jen jednou), vrať se a klepni znovu na Aktualizovat.")
                    Updater.openPermission(this@MainActivity)
                } else {
                    Thread { Updater.run(this@MainActivity, url) { jsMsg(it) } }.start()
                }
            }
        }

        @JavascriptInterface
        fun httpGet(id: String, url: String) {
            val host = try { Uri.parse(url).host ?: "" } catch (e: Exception) { "" }
            if (!host.endsWith("finance.yahoo.com")) { httpDone(id, 0, ""); return }
            Thread {
                try {
                    val (code, body) = Data.http(url)
                    httpDone(id, code, body)
                } catch (e: Exception) {
                    httpDone(id, 0, "")
                }
            }.start()
        }

        @JavascriptInterface
        fun canPin(): Boolean =
            getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported == true

        @JavascriptInterface
        fun pinWidget() {
            runOnUiThread {
                val m = getSystemService(AppWidgetManager::class.java)
                if (m != null && m.isRequestPinAppWidgetSupported) {
                    m.requestPinAppWidget(ComponentName(this@MainActivity, GrafarWidget::class.java), null, null)
                } else {
                    Toast.makeText(this@MainActivity,
                        "Widget přidej podržením prstu na ploše → Widgety → Grafář", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF000000.toInt()
        @Suppress("DEPRECATION")
        window.navigationBarColor = 0xFF000000.toInt()
        web = WebView(this)
        web.setBackgroundColor(0xFF0D1117.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "GrafarApp")
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(req.url)

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                if (req.url.host == HOST) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, req.url)) } catch (e: Exception) { }
                return true
            }
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        root.addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(root)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { doBack() }
        }
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(START_URL)
    }

    private fun httpDone(id: String, code: Int, body: String) {
        runOnUiThread {
            web.evaluateJavascript("window.grafarHttp&&grafarHttp(" + JSONObject.quote(id) + "," + code + "," + JSONObject.quote(body) + ")", null)
        }
    }

    private fun jsMsg(t: String) {
        runOnUiThread { web.evaluateJavascript("window.grafarUpd&&grafarUpd(" + JSONObject.quote(t) + ")", null) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    private fun doBack() {
        web.evaluateJavascript("window.grafarBack?grafarBack():false") { r ->
            if (r != "true") {
                if (web.canGoBack()) web.goBack() else finish()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        doBack()
    }

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val START_URL = "https://appassets.androidplatform.net/assets/www/index.html"
    }
}
