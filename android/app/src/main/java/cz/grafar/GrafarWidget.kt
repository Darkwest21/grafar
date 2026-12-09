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
        if (a == AppWidgetManager.ACTION_APPWIDGET_UPDATE || a == ACTION_REFRESH) {
            val pending = goAsync()
            Thread {
                try {
                    update(context.applicationContext)
                } finally {
                    pending.finish()
                }
            }.start()
        } else {
            super.onReceive(context, intent)
        }
    }

    companion object {
        const val ACTION_REFRESH = "cz.grafar.REFRESH"

        fun refreshAsync(c: Context) {
            val app = c.applicationContext
            Thread { update(app) }.start()
        }

        private fun fmt(v: Double?, cur: String): String {
            if (v == null || v.isNaN()) return "–"
            val f = NumberFormat.getCurrencyInstance(Locale("cs", "CZ"))
            try { f.currency = Currency.getInstance(cur) } catch (e: Exception) { }
            val a = Math.abs(v)
            f.maximumFractionDigits = if (a >= 1000) 0 else if (a >= 1) 2 else 6
            f.minimumFractionDigits = if (a >= 1000) 0 else 2
            return f.format(v)
        }

        private fun pct(v: Double?): String {
            if (v == null || v.isNaN()) return ""
            return (if (v >= 0) "+" else "") + String.format(Locale("cs", "CZ"), "%.2f %%", v)
        }

        fun update(c: Context) {
            val mgr = AppWidgetManager.getInstance(c)
            val ids = mgr.getAppWidgetIds(ComponentName(c, GrafarWidget::class.java))
            if (ids.isEmpty()) return
            val res = try { Data.load(c) } catch (e: Exception) { Result("CZK", emptyList(), "chyba") }
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.removeAllViews(R.id.rows)
            for (r in res.rows) {
                val row = RemoteViews(c.packageName, R.layout.widget_row)
                row.setTextViewText(R.id.sym, r.s)
                row.setTextViewText(R.id.price, fmt(r.price, res.cur))
                row.setTextViewText(R.id.chg, pct(r.change))
                row.setTextColor(R.id.chg, if ((r.change ?: 0.0) >= 0) Color.parseColor("#2FBF71") else Color.parseColor("#F0504A"))
                v.addView(R.id.rows, row)
            }
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            v.setTextViewText(R.id.info, (if (res.error != null) "⚠ " else "") + time + " · " + res.cur)

            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.root, open)
            val refresh = PendingIntent.getBroadcast(c, 1,
                Intent(c, GrafarWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.refresh, refresh)
            mgr.updateAppWidget(ids, v)
        }
    }
}
