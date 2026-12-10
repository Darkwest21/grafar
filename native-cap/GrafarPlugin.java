package cz.darkwest.grafar;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "Grafar")
public class GrafarPlugin extends Plugin {
    @PluginMethod
    public void sync(PluginCall call) {
        String json = call.getString("json", "");
        if (!json.isEmpty() && Data.saveConfig(getContext(), json)) GrafarWidget.refreshAsync(getContext());
        call.resolve();
    }

    @PluginMethod
    public void httpGet(PluginCall call) {
        String url = call.getString("url", "");
        String host = "";
        try { host = new java.net.URL(url).getHost(); } catch (Exception ignored) { }
        if (!url.startsWith("https://") || !host.endsWith(".finance.yahoo.com")) { call.reject("nepovolená adresa"); return; }
        new Thread(() -> {
            JSObject r = new JSObject();
            try {
                java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                con.setConnectTimeout(10000);
                con.setReadTimeout(15000);
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36");
                con.setRequestProperty("Accept", "application/json");
                int code = con.getResponseCode();
                java.io.InputStream st = code >= 400 ? con.getErrorStream() : con.getInputStream();
                StringBuilder sb = new StringBuilder();
                if (st != null) {
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(st, "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    br.close();
                }
                con.disconnect();
                r.put("status", code);
                r.put("body", sb.toString());
            } catch (Exception e) {
                r.put("status", 0);
                r.put("body", "");
            }
            call.resolve(r);
        }).start();
    }

    @PluginMethod
    public void pinWidget(PluginCall call) {
        AppWidgetManager m = getContext().getSystemService(AppWidgetManager.class);
        JSObject r = new JSObject();
        if (m != null && m.isRequestPinAppWidgetSupported()) {
            m.requestPinAppWidget(new ComponentName(getContext(), GrafarWidget.class), null, null);
            r.put("ok", true);
        } else {
            r.put("ok", false);
        }
        call.resolve(r);
    }
}
