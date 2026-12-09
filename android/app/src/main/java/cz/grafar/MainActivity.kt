package cz.grafar

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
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
        window.statusBarColor = 0xFF0D1117.toInt()
        web = WebView(this)
        web.setBackgroundColor(0xFF0D1117.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "GrafarApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                if (req.url.host == HOST) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, req.url)) } catch (e: Exception) { }
                return true
            }
        }
        setContentView(web)
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    companion object {
        const val HOST = "darkwest21.github.io"
        const val URL = "https://darkwest21.github.io/grafar/"
    }
}
