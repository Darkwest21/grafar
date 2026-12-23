package cz.grafar

import android.app.Activity
import android.app.DownloadManager
import android.os.Environment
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

    @Volatile private var pendingOpen: String? = null
    @Volatile private var lastInstall = 0L
    @Volatile private var lastPin = 0L

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("open")?.let { p ->
            pendingOpen = null
            web.evaluateJavascript("window.grafarOpen&&grafarOpen(" + JSONObject.quote(p) + ",true)", null)
        }
    }

    inner class Bridge {
        /* aktualizace uvnitř appky (viz WebUpdate.kt) */
        @JavascriptInterface
        fun webUpdate(n: Int) {
            WebUpdate.update(this@MainActivity, n, { t -> jsMsg(t) },
                { runOnUiThread { web.evaluateJavascript("window.pocApk&&pocApk()", null) } },
                { runOnUiThread { web.clearCache(true); loadWeb() } })
        }

        @JavascriptInterface
        fun webOk() = WebUpdate.ok(this@MainActivity)

        @JavascriptInterface
        fun leave() { runOnUiThread { moveTaskToBack(true) } }

        @JavascriptInterface
        fun openDownloads() { runOnUiThread { this@MainActivity.openDownloads() } }

        @JavascriptInterface
        fun openUrl(url: String) {
            if (!url.startsWith("https://")) return
            runOnUiThread { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.add(this@MainActivity, "odkaz nejde otevřít: " + e.message) } }
        }

        @JavascriptInterface
        fun takeOpen(): String { val p = pendingOpen ?: ""; pendingOpen = null; return p }

        @JavascriptInterface
        fun widgetPeriod(): String = Data.period(this@MainActivity)

        @JavascriptInterface
        fun setWidgetPeriod(p: String) {
            if (p in listOf("h", "d", "w", "m", "y")) { Data.setPeriod(this@MainActivity, p); GrafarWidget.refreshAsync(this@MainActivity) }
        }

        @JavascriptInterface
        fun nativeLog(): String = Log.get(this@MainActivity)

        @JavascriptInterface
        fun log(msg: String) = Log.add(this@MainActivity, "app: " + msg.take(250))

        /* import do portfolia: výběr screenshotů přes systémový výběr fotek (bez oprávnění), text čte ML Kit přímo v telefonu */
        @JavascriptInterface
        fun pickShots() {
            runOnUiThread {
                try {
                    val i = if (android.os.Build.VERSION.SDK_INT >= 33) Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                        .putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX, 10)
                    else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    startActivityForResult(i, 71)
                } catch (e: Exception) {
                    Log.add(this@MainActivity, "import: výběr obrázků chyba " + e.message)
                    web.evaluateJavascript("window.grafarOcr&&grafarOcr(null," + JSONObject.quote("Výběr obrázků se nepodařilo otevřít") + ")", null)
                }
            }
        }

        /* záloha: uloží text do Stažených (bez oprávnění, Android 10+) */
        @JavascriptInterface
        fun saveBackup(name: String, text: String): String = try {
            if (android.os.Build.VERSION.SDK_INT < 29) throw Exception("ukládání do Stažených umí až Android 10")
            val cv = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val u = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw Exception("soubor nejde vytvořit")
            contentResolver.openOutputStream(u)!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            "ok"
        } catch (e: Exception) { Log.add(this@MainActivity, "záloha: chyba " + e.message); "err:" + (e.message ?: "") }

        @JavascriptInterface
        fun pushPx(json: String) { Data.pxPut(this@MainActivity, json) }

        @JavascriptInterface
        fun widgetPx(): String = Data.pxAll(this@MainActivity)

        @JavascriptInterface
        fun pickBackup() {
            runOnUiThread {
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 73)
                } catch (e: Exception) {
                    web.evaluateJavascript("window.grafarBackup&&grafarBackup(null," + JSONObject.quote("Výběr souboru se nepodařilo otevřít") + ")", null)
                }
            }
        }

        @JavascriptInterface
        fun pickFile() {
            runOnUiThread {
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "text/comma-separated-values", "text/plain", "application/vnd.ms-excel", "application/octet-stream")), 72)
                } catch (e: Exception) {
                    web.evaluateJavascript("window.grafarFile&&grafarFile(null,null," + JSONObject.quote("Výběr souboru se nepodařilo otevřít") + ")", null)
                }
            }
        }

        @JavascriptInterface
        fun copy(text: String): Boolean = try {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Grafář – hlášení", text))
            true
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun sync(json: String) {
            if (Data.saveConfig(this@MainActivity, json)) {
                GrafarWidget.refreshAsync(this@MainActivity)
                Alarms.schedule(this@MainActivity)
            }
        }

        @JavascriptInterface
        fun checkAlarmsNow() {
            Thread {
                try { Alarms.check(this@MainActivity) } catch (e: Exception) { }
                runOnUiThread { web.evaluateJavascript("window.grafarFired&&grafarFired()", null) }
            }.start()
        }

        @JavascriptInterface
        fun alarmsFired(): String = Alarms.firedJson(this@MainActivity)

        @JavascriptInterface
        fun alarmFireRep(id: String, title: String, text: String) {
            Alarms.markLast(this@MainActivity, id)
            Log.add(this@MainActivity, "alarm (v aplikaci, opakovaný): $title")
            Alarms.notify(this@MainActivity, id.hashCode(), title, text)
        }

        @JavascriptInterface
        fun alarmLast(): String = Alarms.lastJson(this@MainActivity)

        @JavascriptInterface
        fun alarmFire(id: String, title: String, text: String) {
            Alarms.markFired(this@MainActivity, id)
            Log.add(this@MainActivity, "alarm (v aplikaci): $title")
            Alarms.notify(this@MainActivity, id.hashCode(), title, text)
        }

        @JavascriptInterface
        fun alarmSound(k: String, vol: Int) { Snd.set(this@MainActivity, k, vol) }

        @JavascriptInterface
        fun alarmTest(k: String, vol: Int) {
            Snd.set(this@MainActivity, k, vol)
            Thread { Alarms.notify(this@MainActivity, 4242, "Test alarmu", "Takhle bude vypadat a znít upozornění z Grafáře") }.start()
        }

        @JavascriptInterface
        fun notifAllowed(): Boolean =
            if (android.os.Build.VERSION.SDK_INT >= 33) checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED else true

        @JavascriptInterface
        fun askNotif() {
            if (android.os.Build.VERSION.SDK_INT >= 33) runOnUiThread {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
            }
        }

        @JavascriptInterface
        fun versionCode(): Int = WebUpdate.version(this@MainActivity)

        @JavascriptInterface
        fun installUpdate(url: String) {
            if (!url.startsWith("https://github.com/Darkwest21/grafar/")) return
            // pojistka: opakované klepnutí do 30 s jen znovu otevře Stažené
            val now = System.currentTimeMillis()
            if (now - lastInstall < 30_000) { runOnUiThread { this@MainActivity.openDownloads() }; return }
            lastInstall = now
            runOnUiThread {
                if (!BuildConfig.SELF_UPDATE) {
                    if (!dmDownload(url)) try {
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
        fun exSave(ex: String, key: String, secret: String, pass: String) { Exch.save(this@MainActivity, ex, key, secret, pass) }
        @JavascriptInterface
        fun exClear(ex: String) { Exch.clear(this@MainActivity, ex) }
        @JavascriptInterface
        fun exHint(ex: String): String = if (Exch.has(this@MainActivity, ex)) Exch.keyHint(this@MainActivity, ex).ifBlank { "uložen" } else ""
        @Volatile private var exBusy = false
        @JavascriptInterface
        fun exFetch(ex: String) {
            if (exBusy) return
            exBusy = true
            Thread {
                val r = try { Exch.balances(this@MainActivity, ex) } catch (e: Exception) { JSONObject().put("ok", false).put("err", "" + e.message).toString() }
                exBusy = false
                runOnUiThread { web.evaluateJavascript("window.grafarEx&&grafarEx(" + JSONObject.quote(ex) + "," + JSONObject.quote(r) + ")", null) }
            }.start()
        }

        @JavascriptInterface
        fun canPin(): Boolean =
            getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported == true

        @JavascriptInterface
        fun pinWidget() {
            val now = System.currentTimeMillis()
            if (now - lastPin < 3000) return
            lastPin = now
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

    /* Aktualizace bez oprávnění instalovat: stáhne systémový DownloadManager do Stažených,
       instalaci spustí uživatel klepnutím na oznámení o stažení (instaluje systém, ne Grafář).
       Nová verze při prvním spuštění stažený soubor sama smaže (je to její vlastní stažení). */
    private fun myVersion(): Long = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
    } catch (e: Exception) { 0L }

    private fun dmDownload(url: String): Boolean {
        return try {
            val dm = getSystemService(DownloadManager::class.java) ?: return false
            val pr = getSharedPreferences("upd", MODE_PRIVATE)
            val old = pr.getLong("id", -1L)
            val target = Regex("apk-(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: (myVersion() + 1)
            if (old >= 0) {
                val st = dlStatus(dm, old)
                // stejná verze už se stahuje nebo je stažená: nic nemazat, jen ji znovu nabídnout
                if (pr.getLong("target", -1L) == target && (st == DownloadManager.STATUS_SUCCESSFUL || st == DownloadManager.STATUS_RUNNING || st == DownloadManager.STATUS_PENDING || st == DownloadManager.STATUS_PAUSED)) {
                    Log.add(this, "aktualizace: verze $target už je stažená/stahuje se (stav $st), nestahuji znovu")
                    if (st == DownloadManager.STATUS_SUCCESSFUL) downloaded() else Thread { watch(dm, old) }.start()
                    return true
                }
                Log.add(this, "aktualizace: mažu staré stažení id $old (stav $st)")
                try { dm.remove(old) } catch (e: Exception) { }
            }
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle("Grafář – aktualizace (verze $target)")
                .setDescription("Klepni a dej Instalovat / Aktualizovat")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "grafar-$target.apk")
            val id = dm.enqueue(req)
            pr.edit().putLong("id", id).putLong("target", target).apply()
            Log.add(this, "aktualizace: stahuji verzi $target (id $id), mám ${myVersion()}")
            jsMsg("Stahuji novou verzi…")
            Thread { watch(dm, id) }.start()
            true
        } catch (e: Exception) { false }
    }

    private fun watch(dm: DownloadManager, id: Long) {
        val q = DownloadManager.Query().setFilterById(id)
        for (i in 0 until 600) {
            try {
                dm.query(q)?.use { c ->
                    if (!c.moveToFirst()) { jsMsg("Stahování bylo zrušeno."); return }
                    val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    when (st) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            Log.add(this, "aktualizace: staženo (id $id)")
                            downloaded()
                            return
                        }
                        DownloadManager.STATUS_FAILED -> {
                            Log.add(this, "aktualizace: stažení selhalo, důvod " + c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
                            jsMsg("Stažení se nepovedlo. Zkus to znovu."); return
                        }
                        else -> if (tot > 0) jsMsg("Stahuji novou verzi… " + (done * 100 / tot) + " %")
                    }
                }
            } catch (e: Exception) { }
            Thread.sleep(500)
        }
    }

    private fun dlStatus(dm: DownloadManager, id: Long): Int = try {
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (c.moveToFirst()) c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else -1
        } ?: -1
    } catch (e: Exception) { -1 }

    /* Hotovo: otevře systémový seznam Stažených, kde uživatel klepne na soubor a nainstaluje ho. */
    private fun downloaded() {
        jsMsg("Staženo. Otevírám Stažené soubory: klepni na grafar-…apk a dej Aktualizovat. (Nebo klepni na oznámení nahoře.) Soubor se smaže až po instalaci.")
        runOnUiThread { openDownloads() }
    }

    fun openDownloads() {
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { Log.add(this, "aktualizace: nelze otevřít Stažené: " + e.message) }
    }

    private fun cleanupUpdate() {
        try {
            val pr = getSharedPreferences("upd", MODE_PRIVATE)
            val id = pr.getLong("id", -1L)
            if (id < 0) return
            if (myVersion() >= pr.getLong("target", Long.MAX_VALUE)) {
                Log.add(this, "aktualizace: verze ${myVersion()} nainstalována, mažu stažený soubor (id $id)")
                getSystemService(DownloadManager::class.java)?.remove(id)
                pr.edit().clear().apply()
            }
        } catch (e: Exception) { }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 73) {
            val u = data?.data
            if (resultCode != RESULT_OK || u == null) { web.evaluateJavascript("window.grafarBackup&&grafarBackup(null,'')", null); return }
            Thread {
                val js = try {
                    val b = contentResolver.openInputStream(u)!!.use { it.readBytes() }
                    if (b.size > 5_000_000) throw Exception("soubor je moc velký")
                    "window.grafarBackup&&grafarBackup(" + JSONObject.quote(String(b, Charsets.UTF_8)) + ",null)"
                } catch (e: Exception) {
                    "window.grafarBackup&&grafarBackup(null," + JSONObject.quote("Soubor se nepodařilo načíst: " + e.message) + ")"
                }
                runOnUiThread { web.evaluateJavascript(js, null) }
            }.start()
            return
        }
        if (requestCode != 71 && requestCode != 72) return
        val uris = mutableListOf<Uri>()
        data?.clipData?.let { cd -> for (k in 0 until cd.itemCount) uris.add(cd.getItemAt(k).uri) }
        if (uris.isEmpty()) data?.data?.let { uris.add(it) }
        if (resultCode != RESULT_OK || uris.isEmpty()) {
            web.evaluateJavascript(if (requestCode == 71) "window.grafarOcr&&grafarOcr(null,'')" else "window.grafarFile&&grafarFile(null,null,'')", null)
            return
        }
        if (requestCode == 72) {
            Thread {
                val js = try {
                    val u = uris[0]
                    var name = "soubor"
                    contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val ix = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (ix >= 0) name = c.getString(ix) ?: name } }
                    val b = contentResolver.openInputStream(u)!!.use { it.readBytes() }
                    if (b.size > 8_000_000) throw Exception("soubor je moc velký")
                    "window.grafarFile&&grafarFile(" + JSONObject.quote(name) + "," + JSONObject.quote(android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)) + ",null)"
                } catch (e: Exception) {
                    Log.add(this, "import: soubor chyba " + e.message)
                    "window.grafarFile&&grafarFile(null,null," + JSONObject.quote("Soubor se nepodařilo načíst: " + e.message) + ")"
                }
                runOnUiThread { web.evaluateJavascript(js, null) }
            }.start()
            return
        }
        Thread {
            val out = org.json.JSONArray()
            var err: String? = null
            val rec = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
            for (u in uris.take(10)) {
                try {
                    val img = com.google.mlkit.vision.common.InputImage.fromFilePath(this, u)
                    val res = com.google.android.gms.tasks.Tasks.await(rec.process(img))
                    val lines = org.json.JSONArray()
                    for (b in res.textBlocks) for (l in b.lines) {
                        val r = l.boundingBox ?: continue
                        lines.put(JSONObject().put("t", l.text).put("x", r.left).put("y", r.top).put("r", r.right).put("b", r.bottom))
                    }
                    out.put(JSONObject().put("w", img.width).put("h", img.height).put("lines", lines))
                } catch (e: Exception) {
                    Log.add(this, "import: OCR chyba " + e.message)
                    err = "Některý obrázek se nepodařilo přečíst: " + e.message
                }
            }
            try { rec.close() } catch (e: Exception) { }
            Log.add(this, "import: přečteno " + out.length() + " obrázků")
            val js = "window.grafarOcr&&grafarOcr(" + JSONObject.quote(out.toString()) + "," + (if (err == null) "null" else JSONObject.quote(err)) + ")"
            runOnUiThread { web.evaluateJavascript(js, null) }
        }.start()
    }

    /* stažený obsah, který do 20 s neohlásí, že běží, se zahodí a načte se ten z APK */
    private fun loadWeb() {
        WebUpdate.loading()
        web.loadUrl(START_URL)
        web.removeCallbacks(watchdog)
        web.postDelayed(watchdog, 20_000)
    }

    private val watchdog = Runnable { if (WebUpdate.broken(this)) { web.clearCache(true); web.loadUrl(START_URL) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cleanupUpdate()
        pendingOpen = intent?.getStringExtra("open")
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF000000.toInt()
        @Suppress("DEPRECATION")
        window.navigationBarColor = 0xFF000000.toInt()
        WebUpdate.start(this)
        web = WebView(this)
        web.setBackgroundColor(0xFF0D1117.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "GrafarApp")
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebUpdate.handler(applicationContext))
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
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else loadWeb()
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
                moveTaskToBack(true)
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
