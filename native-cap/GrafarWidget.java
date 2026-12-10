package cz.darkwest.grafar;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.widget.RemoteViews;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Currency;
import java.util.Date;
import java.util.Locale;

public class GrafarWidget extends AppWidgetProvider {
    public static final String ACTION_REFRESH = "cz.darkwest.grafar.REFRESH";

    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent.getAction();
        if (AppWidgetManager.ACTION_APPWIDGET_UPDATE.equals(a) || ACTION_REFRESH.equals(a)) {
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            new Thread(() -> { try { update(app); } finally { pending.finish(); } }).start();
        } else {
            super.onReceive(context, intent);
        }
    }

    public static void refreshAsync(Context c) {
        final Context app = c.getApplicationContext();
        new Thread(() -> update(app)).start();
    }

    static String fmt(Double v, String cur) {
        if (v == null || v.isNaN()) return "–";
        NumberFormat f = NumberFormat.getCurrencyInstance(new Locale("cs", "CZ"));
        try { f.setCurrency(Currency.getInstance(cur)); } catch (Exception e) { }
        double a = Math.abs(v);
        f.setMaximumFractionDigits(a >= 1000 ? 0 : a >= 1 ? 2 : 6);
        f.setMinimumFractionDigits(a >= 1000 ? 0 : 2);
        return f.format(v);
    }

    static String pct(Double v) {
        if (v == null || v.isNaN()) return "";
        return (v >= 0 ? "+" : "") + String.format(new Locale("cs", "CZ"), "%.2f %%", v);
    }

    static void update(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(c, GrafarWidget.class));
        if (ids.length == 0) return;
        Data.Result res;
        try { res = Data.load(c); } catch (Exception e) { res = new Data.Result(); res.cur = "CZK"; res.rows = new java.util.ArrayList<>(); res.error = "chyba"; }
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.removeAllViews(R.id.rows);
        for (Data.Row r : res.rows) {
            RemoteViews row = new RemoteViews(c.getPackageName(), R.layout.widget_row);
            row.setTextViewText(R.id.sym, r.s);
            row.setTextViewText(R.id.price, fmt(r.price, res.cur));
            row.setTextViewText(R.id.chg, pct(r.change));
            row.setTextColor(R.id.chg, (r.change == null || r.change >= 0) ? Color.parseColor("#2FBF71") : Color.parseColor("#F0504A"));
            v.addView(R.id.rows, row);
        }
        String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
        v.setTextViewText(R.id.info, (res.error != null ? "⚠ " : "") + time + " · " + res.cur);
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        v.setOnClickPendingIntent(R.id.root, open);
        PendingIntent refresh = PendingIntent.getBroadcast(c, 1,
            new Intent(c, GrafarWidget.class).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        v.setOnClickPendingIntent(R.id.refresh, refresh);
        mgr.updateAppWidget(ids, v);
    }
}
