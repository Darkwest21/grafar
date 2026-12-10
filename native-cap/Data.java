package cz.darkwest.grafar;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public class Data {
    static final String DEFAULT = "{\"cur\":\"CZK\",\"items\":[{\"s\":\"BTC\",\"cg\":\"bitcoin\"},{\"s\":\"ETH\",\"cg\":\"ethereum\"},{\"s\":\"XAU\",\"cg\":\"pax-gold\"},{\"s\":\"XAG\",\"cg\":\"kinesis-silver\"},{\"s\":\"AAPL\",\"td\":\"AAPL\"}]}";

    public static class Row { public String s; public Double price; public Double change; Row(String s, Double p, Double c) { this.s = s; price = p; change = c; } }
    public static class Result { public String cur; public List<Row> rows; public String error; }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("grafar", Context.MODE_PRIVATE); }

    public static boolean saveConfig(Context c, String json) {
        String old = prefs(c).getString("config", null);
        if (json.equals(old)) return false;
        prefs(c).edit().putString("config", json).apply();
        return true;
    }

    static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; } }

    static String get(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(10000);
        con.setReadTimeout(15000);
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36");
        con.setRequestProperty("Accept", "application/json");
        try {
            int code = con.getResponseCode();
            if (code < 200 || code > 299) throw new Exception("HTTP " + code);
            InputStream st = con.getInputStream();
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(st, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            return sb.toString();
        } finally {
            con.disconnect();
        }
    }

    static String opt(JSONObject o, String k) {
        if (!o.has(k) || o.isNull(k)) return null;
        String v = o.optString(k);
        return v.trim().isEmpty() ? null : v;
    }

    public static Result load(Context c) {
        JSONObject cfg;
        try { cfg = new JSONObject(prefs(c).getString("config", DEFAULT)); } catch (Exception e) { try { cfg = new JSONObject(DEFAULT); } catch (Exception x) { cfg = new JSONObject(); } }
        String cur = cfg.optString("cur", "CZK");
        if (cur.trim().isEmpty()) cur = "CZK";
        String kCG = cfg.optString("kCG", "");
        JSONArray arr = cfg.optJSONArray("items");
        if (arr == null) arr = new JSONArray();
        List<String[]> items = new ArrayList<>();
        for (int i = 0; i < arr.length() && items.size() < 8; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            items.add(new String[]{o.optString("s", "?"), opt(o, "cg"), opt(o, "td"), opt(o, "yf")});
        }
        List<String> errors = new ArrayList<>();
        Map<String, Double> usd = new HashMap<>();
        usd.put("USD", 1.0);
        try {
            JSONObject r = new JSONObject(get("https://api.frankfurter.dev/v1/latest?base=USD")).getJSONObject("rates");
            Iterator<String> it = r.keys();
            while (it.hasNext()) { String k = it.next(); usd.put(k, r.getDouble(k)); }
        } catch (Exception e) { errors.add("kurz"); }
        Double rate = usd.get(cur);
        if (rate == null) rate = Double.NaN;

        Map<String, Double[]> q = new HashMap<>();
        LinkedHashSet<String> cg = new LinkedHashSet<>();
        for (String[] it : items) if (it[1] != null) cg.add(it[1]);
        if (!cg.isEmpty()) {
            try {
                String u = "https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&ids=" + enc(String.join(",", cg)) + "&price_change_percentage=24h";
                if (!kCG.trim().isEmpty()) u += "&x_cg_demo_api_key=" + enc(kCG);
                JSONArray a = new JSONArray(get(u));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    Double ch = o.isNull("price_change_percentage_24h") ? null : o.getDouble("price_change_percentage_24h");
                    q.put("cg:" + o.getString("id"), new Double[]{o.getDouble("current_price"), ch});
                }
            } catch (Exception e) { errors.add("krypto"); }
        }
        for (String[] it : items) {
            if (it[1] != null || (it[2] == null && it[3] == null)) continue;
            String sym = it[3] != null ? it[3] : it[2].split(":")[0];
            try {
                JSONObject m = new JSONObject(get("https://query1.finance.yahoo.com/v8/finance/chart/" + enc(sym) + "?range=1d&interval=1d"))
                    .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta");
                String mc = m.optString("currency", "USD");
                double k;
                if (mc.equals("USD")) k = 1.0;
                else if (mc.equals("GBp") || mc.equals("GBX")) { Double g = usd.get("GBP"); k = g == null ? Double.NaN : 1.0 / 100.0 / g; }
                else { Double g = usd.get(mc); k = g == null ? Double.NaN : 1.0 / g; }
                double p = m.getDouble("regularMarketPrice") * k;
                double pc = (m.has("chartPreviousClose") ? m.optDouble("chartPreviousClose") : m.optDouble("previousClose")) * k;
                q.put("td:" + (it[2] != null ? it[2] : it[3]), new Double[]{p, (Double.isNaN(pc) || pc == 0) ? null : (p / pc - 1) * 100});
            } catch (Exception e) { errors.add(it[0]); }
        }
        Result res = new Result();
        res.cur = cur;
        res.rows = new ArrayList<>();
        for (String[] it : items) {
            Double[] v = q.get(it[1] != null ? "cg:" + it[1] : "td:" + (it[2] != null ? it[2] : it[3]));
            res.rows.add(new Row(it[0], v == null ? null : v[0] * rate, v == null ? null : v[1]));
        }
        res.error = errors.isEmpty() ? null : String.join(", ", errors);
        return res;
    }
}
