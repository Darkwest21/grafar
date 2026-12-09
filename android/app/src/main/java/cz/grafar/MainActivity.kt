package cz.grafar

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import android.os.Bundle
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
            Thread { downloadAndInstall(url) }.start()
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
        setContentView(web)
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(START_URL)
    }

    private fun jsMsg(t: String) {
        runOnUiThread { web.evaluateJavascript("window.grafarUpd&&grafarUpd(" + JSONObject.quote(t) + ")", null) }
    }

    private fun downloadAndInstall(url: String) {
        try {
            val f = File(cacheDir, "grafar-update.apk")
            var con = URL(url).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = true
            con.connectTimeout = 15000
            con.readTimeout = 30000
            var hops = 0
            while (con.responseCode in 300..399 && hops < 5) {
                val loc = con.getHeaderField("Location") ?: break
                con.disconnect()
                con = URL(URL(url), loc).openConnection() as HttpURLConnection
                hops++
            }
            val total = con.contentLengthLong
            var done = 0L
            var lastPct = -1
            con.inputStream.use { input ->
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct / 10 != lastPct / 10) { lastPct = pct; jsMsg("Stahuji novou verzi… $pct %") }
                        }
                    }
                }
            }
            con.disconnect()
            runOnUiThread { openInstaller(f) }
        } catch (e: Exception) {
            jsMsg("Stažení se nepovedlo, otevírám prohlížeč.")
            runOnUiThread { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (x: Exception) { } }
        }
    }

    private fun openInstaller(f: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            jsMsg("Povol Grafáři instalaci aplikací, vrať se a klepni znovu na Stáhnout a aktualizovat.")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        jsMsg("Potvrď v okně Androidu Aktualizovat. Seznam a nastavení zůstanou.")
        startActivity(i)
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
        const val HOST = "appassets.androidplatform.net"
        const val START_URL = "https://appassets.androidplatform.net/assets/www/index.html"
    }
}
