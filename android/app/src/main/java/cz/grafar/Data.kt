package cz.grafar

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Item(val s: String, val cg: String?, val td: String?, val yf: String?, val n: String?, val t: String?, val img: String?, val img2: String?, val cur: String? = null, val h: List<Pair<Item, Double>>? = null, val hid: Boolean = false)
data class Row(val s: String, val price: Double?, val change: Double?, val name: String? = null, val logo: android.graphics.Bitmap? = null, val badge: String = "", val cur: String = "USD", val hid: Boolean = false)
data class Result(val cur: String, val rows: List<Row>, val error: String?)

object Data {
    private const val DEFAULT = """{"cur":"CZK","kTD":"","kCG":"","items":[
        {"s":"BTC","cg":"bitcoin"},{"s":"ETH","cg":"ethereum"},
        {"s":"XAU","cg":"pax-gold"},{"s":"XAG","cg":"kinesis-silver"},{"s":"AAPL","td":"AAPL"}]}"""

    fun prefs(c: Context) = c.getSharedPreferences("grafar", Context.MODE_PRIVATE)

    /* poslední ceny sdílené mezi apkou a widgetem: klíč → [cena v USD, čas v ms] */
    @Synchronized
    fun pxPut(c: Context, json: String) {
        try {
            val sp = c.getSharedPreferences("grafar_px", Context.MODE_PRIVATE)
            val cur = try { JSONObject(sp.getString("px", "{}")!!) } catch (e: Exception) { JSONObject() }
            val n = JSONObject(json)
            for (k in n.keys()) {
                val a = n.getJSONArray(k)
                val old = cur.optJSONArray(k)
                if (old == null || old.optLong(1) <= a.optLong(1)) cur.put(k, a)
            }
            sp.edit().putString("px", cur.toString()).apply()
        } catch (e: Exception) { }
    }
    fun pxAll(c: Context): String = c.getSharedPreferences("grafar_px", Context.MODE_PRIVATE).getString("px", "{}") ?: "{}"

    fun saveConfig(c: Context, json: String): Boolean {
        val old = prefs(c).getString("config", null)
        if (old == json) return false
        prefs(c).edit().putString("config", json).apply()
        return true
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun http(url: String): Pair<Int, String> {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10000
        con.readTimeout = 15000
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
        con.setRequestProperty("Accept", "application/json")
        try {
            val code = con.responseCode
            val st = if (code < 400) con.inputStream else con.errorStream
            return Pair(code, st?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            con.disconnect()
        }
    }

    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10000
        con.readTimeout = 15000
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
        con.setRequestProperty("Accept", "application/json")
        try {
            val code = con.responseCode
            if (code !in 200..299) throw Exception("HTTP $code " + (URL(url).host))
            return con.inputStream.bufferedReader().use { it.readText() }
        } finally {
            con.disconnect()
        }
    }

    private fun opt(o: JSONObject, k: String): String? =
        if (o.has(k) && !o.isNull(k)) o.optString(k).takeIf { it.isNotBlank() } else null

    /* období změny ve widgetu: h = hodina, d = den, w = týden, m = měsíc */
    fun period(c: Context): String = prefs(c).getString("per", "d")?.takeIf { it in listOf("h", "d", "w", "m", "y") } ?: "d"
    fun setPeriod(c: Context, p: String) { prefs(c).edit().putString("per", p).apply() }

    class YQ(val price: Double, val change: Double?, val cur: String)

    fun yahoo(sym: String, per: String): YQ {
        val q = when (per) { "h" -> "range=1d&interval=5m"; "w", "m" -> "range=3mo&interval=1d"; "y" -> "range=2y&interval=1wk"; else -> "range=1d&interval=1d" }
        val (code, body) = http("https://query1.finance.yahoo.com/v8/finance/chart/" + enc(sym) + "?" + q)
        if (code !in 200..299) throw Exception("HTTP $code")
        val r = JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val m = r.getJSONObject("meta")
        val p = m.getDouble("regularMarketPrice")
        val cur = m.optString("currency", "USD")
        if (per == "d") {
            val pc = if (m.has("chartPreviousClose")) m.optDouble("chartPreviousClose") else m.optDouble("previousClose")
            return YQ(p, if (pc.isNaN() || pc == 0.0) null else (p / pc - 1) * 100, cur)
        }
        val ts = r.optJSONArray("timestamp") ?: return YQ(p, null, cur)
        val cl = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).optJSONArray("close") ?: return YQ(p, null, cur)
        val lastT = ts.getLong(ts.length() - 1)
        val target = lastT - when (per) { "h" -> 3600L; "w" -> 7 * 86400L; "y" -> 365 * 86400L; else -> 30 * 86400L }
        var base = Double.NaN
        for (i in 0 until ts.length()) {
            if (ts.getLong(i) > target) break
            if (!cl.isNull(i)) base = cl.getDouble(i)
        }
        if (base.isNaN()) for (i in 0 until cl.length()) if (!cl.isNull(i)) { base = cl.getDouble(i); break }
        return YQ(p, if (base.isNaN() || base == 0.0) null else (p / base - 1) * 100, cur)
    }

    fun load(c: Context, max: Int = 8): Result {
        val per = period(c)
        val cfg = try {
            JSONObject(prefs(c).getString("config", null) ?: DEFAULT)
        } catch (e: Exception) {
            JSONObject(DEFAULT)
        }
        val cur = cfg.optString("cur", "CZK").ifBlank { "CZK" }
        val kTD = cfg.optString("kTD", "")
        val kCG = cfg.optString("kCG", "")
        val arr = cfg.optJSONArray("items") ?: JSONArray()
        fun parse(o: JSONObject): Item {
            val ha = o.optJSONArray("h")
            val h = if (ha == null) null else (0 until ha.length()).map { ha.getJSONObject(it) }.map { Pair(parse(it), it.optDouble("q", 0.0)) }
            return Item(o.optString("s", "?"), opt(o, "cg"), opt(o, "td"), opt(o, "yf"), opt(o, "n"), opt(o, "t"), opt(o, "img"), opt(o, "img2"), opt(o, "cur"), h, o.optInt("hid", 0) == 1)
        }
        val items = (0 until arr.length()).map { parse(arr.getJSONObject(it)) }.take(max)
        // portfolia: ceny se stahují za všechny jejich položky
        val all = (items.filter { it.t != "pf" } + items.flatMap { it.h?.map { x -> x.first } ?: emptyList() })
            .distinctBy { (it.cg ?: "") + "|" + (it.td ?: it.yf ?: "") }
        val errors = mutableListOf<String>()

        val usdRates = HashMap<String, Double>()
        usdRates["USD"] = 1.0
        try {
            val r = JSONObject(get("https://api.frankfurter.dev/v1/latest?base=USD")).getJSONObject("rates")
            for (k in r.keys()) usdRates[k] = r.getDouble(k)
            prefs(c).edit().putString("rates", r.toString()).apply()
        } catch (e: Exception) {
            Log.add(c, "widget: kurzy chyba: " + e.message)
            try { val r = JSONObject(prefs(c).getString("rates", "{}")!!); for (k in r.keys()) usdRates[k] = r.getDouble(k) } catch (e2: Exception) { }
            errors.add("kurz")
        }
        val rate = usdRates[cur] ?: Double.NaN
        fun toUsd(c: String?): Double = when {
            c == null || c == "USD" -> 1.0
            c == "GBp" || c == "GBX" -> 1.0 / 100.0 / (usdRates["GBP"] ?: Double.NaN)
            else -> 1.0 / (usdRates[c] ?: Double.NaN)
        }

        val quotes = HashMap<String, Pair<Double, Double?>>()
        val cgIds = all.mapNotNull { it.cg }.distinct()
        if (cgIds.isNotEmpty()) {
            try {
                var u = "https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&ids=" +
                    enc(cgIds.joinToString(",")) + "&price_change_percentage=1h,24h,7d,30d,1y"
                if (kCG.isNotBlank()) u += "&x_cg_demo_api_key=" + enc(kCG)
                val a = JSONArray(get(u))
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val f = when (per) { "h" -> "price_change_percentage_1h_in_currency"; "w" -> "price_change_percentage_7d_in_currency"; "m" -> "price_change_percentage_30d_in_currency"; "y" -> "price_change_percentage_1y_in_currency"; else -> "price_change_percentage_24h_in_currency" }
                    val ch = if (o.has(f) && !o.isNull(f)) o.getDouble(f) else if (per == "d" && !o.isNull("price_change_percentage_24h")) o.getDouble("price_change_percentage_24h") else null
                    quotes["cg:" + o.getString("id")] = Pair(o.getDouble("current_price"), ch)
                }
            } catch (e: Exception) {
                Log.add(c, "widget: CoinGecko chyba: " + e.message)
            }
            // záloha: Yahoo (např. BTC-USD) pro krypto, které CoinGecko nevrátil
            for (i in all.filter { it.cg != null && !quotes.containsKey("cg:" + it.cg) }) {
                val ys = when (i.s.uppercase()) { "XAU" -> "GC=F"; "XAG" -> "SI=F"; else -> i.s.uppercase() + "-USD" }
                try {
                    val y = yahoo(ys, per)
                    quotes["cg:" + i.cg] = Pair(y.price, y.change)
                } catch (e: Exception) {
                    Log.add(c, "widget: Yahoo $ys chyba: " + e.message)
                }
            }
            for (i in all.filter { it.cg != null && !quotes.containsKey("cg:" + it.cg) }) errors.add(i.s)
        }
        for (i in all.filter { it.cg == null && (it.td != null || it.yf != null) }) {
            val sym = i.yf ?: i.td!!.substringBefore(":")
            try {
                val y = yahoo(sym, per)
                quotes["td:" + (i.td ?: i.yf)] = Pair(y.price * toUsd(y.cur), y.change)
            } catch (e: Exception) {
                Log.add(c, "widget: Yahoo $sym chyba: " + e.message)
                errors.add(i.s)
            }
        }

        val cacheP = c.getSharedPreferences("grafar_cache", Context.MODE_PRIVATE)
        for ((k, q) in quotes) cacheP.edit().putString(k + "|" + per, q.first.toString() + ";" + (q.second?.toString() ?: "")).apply()
        // čerstvé ceny předat apce
        try {
            val now = System.currentTimeMillis(); val o = JSONObject()
            for ((k, q) in quotes) if (q.first > 0) o.put(k, JSONArray().put(q.first).put(now))
            pxPut(c, o.toString())
        } catch (e: Exception) { }
        val px = try { JSONObject(pxAll(c)) } catch (e: Exception) { JSONObject() }
        for (i in all) {
            val k = if (i.cg != null) "cg:" + i.cg else "td:" + (i.td ?: i.yf)
            if (!quotes.containsKey(k)) cacheP.getString(k + "|" + per, null)?.split(";")?.let { x ->
                x[0].toDoubleOrNull()?.let { quotes[k] = Pair(it, x.getOrNull(1)?.toDoubleOrNull()) }
            }
            // když widget cenu nestáhl, vezme poslední cenu z apky (pokud je)
            if (!quotes.containsKey(k) || errors.contains(i.s)) px.optJSONArray(k)?.let { a ->
                val pz = a.optDouble(0); if (pz > 0) quotes[k] = Pair(pz, quotes[k]?.second)
            }
        }
        if (errors.isNotEmpty()) Log.add(c, "widget: nenačteno: " + errors.joinToString(", "))
        fun key(i: Item) = if (i.cg != null) "cg:" + i.cg else "td:" + (i.td ?: i.yf)
        val rows = items.map { i ->
            if (i.t == "pf") {
                val rc = i.cur ?: cur
                var v = 0.0; var v0 = 0.0; var ok = 0
                for ((it, q) in i.h ?: emptyList()) {
                    val qq = quotes[key(it)] ?: continue
                    val x = qq.first * q; v += x; v0 += x / (1 + (qq.second ?: 0.0) / 100); ok++
                }
                val n = i.h?.size ?: 0
                return@map Row(i.s, if (ok > 0) v * (usdRates[rc] ?: Double.NaN) else null, if (ok > 0 && v0 > 0) (v / v0 - 1) * 100 else null,
                    (i.n ?: "Portfolio") + " · " + n + " pol." + (if (ok < n) " (" + (n - ok) + " bez ceny)" else ""), Logos.get(c, i.img, i.img2), "💼", rc, i.hid)
            }
            val q = quotes[if (i.cg != null) "cg:" + i.cg else "td:" + (i.td ?: i.yf)]
            val badge = when (i.s.uppercase()) { "XAU" -> "Au"; "XAG" -> "Ag"; else -> i.s.take(4) }
            val rc = i.cur ?: cur
            Row(i.s, q?.first?.times(usdRates[rc] ?: Double.NaN), q?.second, i.n, if (i.t == "metal") null else Logos.get(c, i.img, i.img2), badge, rc)
        }
        return Result(cur, rows, if (errors.isEmpty()) null else errors.joinToString(", "))
    }
}
