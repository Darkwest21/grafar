package cz.grafar

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Currency
import java.util.Date
import java.util.Locale

class GrafarWidget : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        val a = intent.action
        if (a == ACTION_COOL_END) { coolState(context.applicationContext); return }
        if (a == ACTION_REFRESH) {
            // odpočet: ⟳ ve widgetu jde použít nejvýš jednou za 30 s, aby zdroje dat neblokovaly
            val left = Data.prefs(context).getLong("rfCool", 0L) - System.currentTimeMillis()
            if (left > 0) { Log.add(context, "widget: ⟳ ignorováno, odpočet ještě " + (left / 1000) + " s"); coolState(context.applicationContext); return }
        }
        if (a == ACTION_PERIOD || a == ACTION_REFRESH) {
            // pojistka proti divokému klepání (⟳ i období): dokud se načítá (max 8 s) a ještě 0,2 s potom, další klepnutí se ignorují
            val pp = Data.prefs(context)
            val lock = pp.getLong("perLock", 0L)
            if (System.currentTimeMillis() - lock < 8000) { Log.add(context, "widget: klepnutí ignorováno (načítá se)"); return }
            pp.edit().putLong("perLock", System.currentTimeMillis()).commit()
        }
        if (a == ACTION_PERIOD) {
            val order = listOf("h", "d", "w", "m", "y")
            val cur = Data.period(context)
            Data.setPeriod(context, order[(order.indexOf(cur) + 1) % order.size])
            perFlash(context.applicationContext)
            Log.add(context, "widget: období " + Data.period(context))
        }
        if (a == AppWidgetManager.ACTION_APPWIDGET_UPDATE || a == AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED || a == ACTION_REFRESH || a == ACTION_PERIOD) {
            val pending = goAsync()
            val manual = a == ACTION_REFRESH || a == ACTION_PERIOD
            if (manual) busy(context.applicationContext)
            // příjem držíme otevřený nejvýš 8 s; dlouhé držení vysílání může skončit hláškou „Aplikace nereaguje“
            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            val fin = { if (done.compareAndSet(false, true)) try { pending.finish() } catch (e: Exception) { } }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ fin() }, 8000)
            Thread {
                try {
                    val t0 = System.currentTimeMillis()
                    Log.add(context, if (manual) "widget: obnova klepnutím" else "widget: automatická obnova")
                    update(context.applicationContext, if (manual) (if (a == ACTION_PERIOD) t0 + 600 else t0) else 0L)
                    // po zobrazení nového písmena ještě 0,2 s klepnutí nebrat
                    if (manual) Data.prefs(context).edit().putLong("perLock", System.currentTimeMillis() - 8000 + 200).commit()
                    if (a == ACTION_REFRESH) startCool(context.applicationContext)
                } catch (e: Exception) {
                } finally {
                    fin()
                }
            }.start()
        } else {
            super.onReceive(context, intent)
        }
    }

    companion object {
        const val ACTION_REFRESH = "cz.grafar.REFRESH"
        const val ACTION_PERIOD = "cz.grafar.PERIOD"
        const val ACTION_COOL_END = "cz.grafar.COOL_END"
        const val COOL_MS = 30_000L

        fun startCool(c: Context) {
            val until = System.currentTimeMillis() + COOL_MS
            Data.prefs(c).edit().putLong("rfCool", until).commit()
            try {
                val am = c.getSystemService(android.app.AlarmManager::class.java)
                val pi = PendingIntent.getBroadcast(c, 9, Intent(c, GrafarWidget::class.java).setAction(ACTION_COOL_END), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val at = android.os.SystemClock.elapsedRealtime() + COOL_MS + 100
                try { am.setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi) }
                catch (e: SecurityException) { am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi) }
            } catch (e: Exception) { }
            // přesný konec odpočtu přes plánovač úloh (bez zvláštního oprávnění)
            try {
                val js = c.getSystemService(android.app.job.JobScheduler::class.java)
                js.schedule(android.app.job.JobInfo.Builder(4711, ComponentName(c, CoolJob::class.java))
                    .setMinimumLatency(COOL_MS + 150).setOverrideDeadline(COOL_MS + 1500).build())
            } catch (e: Exception) { }
            coolState(c)
        }

        /* ⟳ podle odpočtu: během něj zlatý odpočet sekund, potom zase ⟳ */
        fun coolView(c: Context, v: RemoteViews) {
            val left = Data.prefs(c).getLong("rfCool", 0L) - System.currentTimeMillis()
            if (left > 0) {
                // během čekání odpočet sekund ve žlutém kroužku; klepnutí nic nedělá
                v.setTextViewText(R.id.refresh, "")
                v.setInt(R.id.refresh, "setBackgroundResource", R.drawable.widget_btn_busy)
                v.setViewVisibility(R.id.busy, android.view.View.GONE)
                v.setChronometer(R.id.cool, android.os.SystemClock.elapsedRealtime() + left, "%s", true)
                v.setChronometerCountDown(R.id.cool, true)
                v.setViewVisibility(R.id.cool, android.view.View.VISIBLE)
            } else {
                v.setChronometer(R.id.cool, android.os.SystemClock.elapsedRealtime(), "%s", false)
                v.setViewVisibility(R.id.cool, android.view.View.GONE)
                v.setTextViewText(R.id.refresh, "⟳")
                v.setTextColor(R.id.refresh, Color.parseColor("#111111"))
                v.setInt(R.id.refresh, "setBackgroundResource", R.drawable.widget_btn)
                v.setViewVisibility(R.id.busy, android.view.View.GONE)
            }
        }

        fun coolState(c: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, GrafarWidget::class.java))
                val v = RemoteViews(c.packageName, R.layout.widget)
                coolView(c, v)
                mgr.partiallyUpdateAppWidget(ids, v)
            } catch (e: Exception) { }
        }
        private fun perLabel(p: String) = p.uppercase()

        /* jen jedno načítání najednou; když přijde další požadavek během načítání, proběhne ještě jednou hned potom */
        private val running = java.util.concurrent.atomic.AtomicBoolean(false)
        private val again = java.util.concurrent.atomic.AtomicBoolean(false)

        fun update(c: Context, t0: Long = 0L) {
            if (!running.compareAndSet(false, true)) { again.set(true); return }
            try {
                var t = t0
                do { again.set(false); doUpdate(c, t); t = 0L } while (again.get())
            } finally { running.set(false) }
        }

        fun refreshAsync(c: Context) {
            val app = c.applicationContext
            Thread { update(app) }.start()
        }

        private fun fmt(v: Double?, cur: String): String {
            if (v == null || v.isNaN()) return "–"
            val f = NumberFormat.getCurrencyInstance(Locale("cs", "CZ"))
            try { f.currency = Currency.getInstance(cur) } catch (e: Exception) { }
            val a = Math.abs(v)
            // stejné zaokrouhlení jako v apce
            f.maximumFractionDigits = if (a >= 1000) 0 else if (a >= 1) 2 else if (a >= 0.01) 4 else 8
            f.minimumFractionDigits = if (a >= 1000) 0 else 2
            return f.format(v)
        }

        private fun pct(v: Double?): String {
            if (v == null || v.isNaN()) return ""
            return (if (v >= 0) "+" else "") + String.format(Locale("cs", "CZ"), "%.2f %%", v)
        }

        /* okamžitá odezva po klepnutí: točící se kolečko a „Načítám…“ */
        /* písmeno se hned přepne a krátce zezlátne, ať je vidět, že klepnutí prošlo */
        fun perFlash(c: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, GrafarWidget::class.java))
                val v = RemoteViews(c.packageName, R.layout.widget)
                v.setTextViewText(R.id.per, "⏳")
                v.setInt(R.id.per, "setBackgroundResource", R.drawable.widget_per_on)
                v.setTextColor(R.id.per, Color.parseColor("#111111"))
                mgr.partiallyUpdateAppWidget(ids, v)
            } catch (e: Exception) { }
        }

        fun busy(c: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, GrafarWidget::class.java))
                val v = RemoteViews(c.packageName, R.layout.widget)
                v.setTextViewText(R.id.refresh, "")
                v.setInt(R.id.refresh, "setBackgroundResource", R.drawable.widget_btn_busy)
                v.setViewVisibility(R.id.busy, android.view.View.VISIBLE)
                v.setViewVisibility(R.id.cool, android.view.View.GONE)
                v.setTextViewText(R.id.info, "Načítám…")
                mgr.partiallyUpdateAppWidget(ids, v)
            } catch (e: Exception) { }
        }

        private fun rowsFor(mgr: AppWidgetManager, ids: IntArray): Int {
            return try {
                val o = mgr.getAppWidgetOptions(ids[0])
                val h = maxOf(o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0))
                if (h <= 0) 8 else ((h - 90) / 38).coerceIn(2, 12)
            } catch (e: Exception) { 8 }
        }

        private fun doUpdate(c: Context, t0: Long = 0L) {
            try { Alarms.schedule(c) } catch (e: Exception) { }
            val mgr = AppWidgetManager.getInstance(c)
            val ids = mgr.getAppWidgetIds(ComponentName(c, GrafarWidget::class.java))
            if (ids.isEmpty()) return
            val res = try { Data.load(c, rowsFor(mgr, ids)) } catch (e: Exception) { Log.add(c, "widget: chyba " + e); Result("CZK", emptyList(), "chyba") }
            if (t0 > 0) { val d = 700 - (System.currentTimeMillis() - t0); if (d > 0) Thread.sleep(d) }
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.removeAllViews(R.id.rows)
            for ((ri, r) in res.rows.withIndex()) {
                val row = RemoteViews(c.packageName, R.layout.widget_row)
                row.setTextViewText(R.id.sym, r.s)
                // klepnutí na logo nebo jméno otevře graf (detail) té položky v apce
                val hit = PendingIntent.getActivity(c, 100 + ri,
                    Intent(c, MainActivity::class.java).putExtra("open", "item:" + r.s).setData(android.net.Uri.parse("grafar://item/" + android.net.Uri.encode(r.s))).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                row.setOnClickPendingIntent(R.id.hit1, hit)
                row.setOnClickPendingIntent(R.id.hit2, hit)
                row.setTextViewText(R.id.name, r.name ?: "")
                row.setViewVisibility(R.id.name, if (r.name.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE)
                if (r.logo != null) {
                    row.setImageViewBitmap(R.id.logo, r.logo)
                    row.setViewVisibility(R.id.logo, android.view.View.VISIBLE)
                    row.setViewVisibility(R.id.badge, android.view.View.GONE)
                } else {
                    row.setTextViewText(R.id.badge, r.badge)
                    if (r.badge == "💼") row.setTextViewTextSize(R.id.badge, android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
                }
                row.setTextViewText(R.id.price, if (r.hid) "•••• " + r.cur else fmt(r.price, r.cur))
                row.setTextViewText(R.id.chg, if (r.change == null || r.change.isNaN()) "" else pct(r.change) + " " + Data.period(c).uppercase().let { if (it == "H") "1H" else if (it == "D") "1D" else if (it == "W") "7D" else if (it == "M") "1M" else "1Y" })
                row.setTextColor(R.id.chg, if ((r.change ?: 0.0) >= 0) Color.parseColor("#2FBF71") else Color.parseColor("#F0504A"))
                row.setViewVisibility(R.id.div, if (ri == res.rows.size - 1) android.view.View.INVISIBLE else android.view.View.VISIBLE)
                v.addView(R.id.rows, row)
            }
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            v.setTextViewText(R.id.info, (if (res.error != null) "⚠ " else "") + time + (if (res.rows.map { it.cur }.distinct().size == 1 && res.rows.isNotEmpty()) " · " + res.rows[0].cur else ""))

            // klepnutí na widget aplikaci neotevírá (uživatel se uklikával); funguje jen tlačítko ⟳
            val refresh = PendingIntent.getBroadcast(c, 1,
                Intent(c, GrafarWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.refresh, refresh)
            v.setOnClickPendingIntent(R.id.per, PendingIntent.getBroadcast(c, 2,
                Intent(c, GrafarWidget::class.java).setAction(ACTION_PERIOD),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setTextViewText(R.id.per, perLabel(Data.period(c)))
            v.setInt(R.id.per, "setBackgroundResource", R.drawable.widget_per)
            v.setTextColor(R.id.per, Color.parseColor("#F2B33D"))
            // ozubené kolečko otevře v aplikaci nastavení widgetu
            v.setOnClickPendingIntent(R.id.gear, PendingIntent.getActivity(c, 3,
                Intent(c, MainActivity::class.java).putExtra("open", "widget")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            // text Grafář otevře hlavní obrazovku aplikace
            v.setOnClickPendingIntent(R.id.title, PendingIntent.getActivity(c, 4,
                Intent(c, MainActivity::class.java).putExtra("open", "home")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            coolView(c, v)
            mgr.updateAppWidget(ids, v)
            Log.add(c, "widget: hotovo, " + res.rows.count { it.price != null } + "/" + res.rows.size + " cen" + (res.error?.let { ", chybí: $it" } ?: ""))
        }
    }
}
