package cz.grafar

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Item(val s: String, val cg: String?, val td: String?, val yf: String?)
data class Row(val s: String, val price: Double?, val change: Double?)
data class Result(val cur: String, val rows: List<Row>, val error: String?)

object Data {
    private const val DEFAULT = """{"cur":"CZK","kTD":"","kCG":"","items":[
        {"s":"BTC","cg":"bitcoin"},{"s":"ETH","cg":"ethereum"},
        {"s":"XAU","cg":"pax-gold"},{"s":"XAG","cg":"kinesis-silver"},{"s":"AAPL","td":"AAPL"}]}"""

    fun prefs(c: Context) = c.getSharedPreferences("grafar", Context.MODE_PRIVATE)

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
        con.setRequestProperty("User-Agent", "Grafar-Android")
        con.setRequestProperty("Accept", "application/json")
        try {
            return con.inputStream.bufferedReader().use { it.readText() }
        } finally {
            con.disconnect()
        }
    }

    private fun opt(o: JSONObject, k: String): String? =
        if (o.has(k) && !o.isNull(k)) o.optString(k).takeIf { it.isNotBlank() } else null

    fun load(c: Context): Result {
        val cfg = try {
            JSONObject(prefs(c).getString("config", null) ?: DEFAULT)
        } catch (e: Exception) {
            JSONObject(DEFAULT)
        }
        val cur = cfg.optString("cur", "CZK").ifBlank { "CZK" }
        val kTD = cfg.optString("kTD", "")
        val kCG = cfg.optString("kCG", "")
        val arr = cfg.optJSONArray("items") ?: JSONArray()
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }
            .map { Item(it.optString("s", "?"), opt(it, "cg"), opt(it, "td"), opt(it, "yf")) }
            .take(8)
        val errors = mutableListOf<String>()

        val usdRates = HashMap<String, Double>()
        usdRates["USD"] = 1.0
        try {
            val r = JSONObject(get("https://api.frankfurter.dev/v1/latest?base=USD")).getJSONObject("rates")
            for (k in r.keys()) usdRates[k] = r.getDouble(k)
        } catch (e: Exception) {
            errors.add("kurz")
        }
        val rate = usdRates[cur] ?: Double.NaN
        fun toUsd(c: String?): Double = when {
            c == null || c == "USD" -> 1.0
            c == "GBp" || c == "GBX" -> 1.0 / 100.0 / (usdRates["GBP"] ?: Double.NaN)
            else -> 1.0 / (usdRates[c] ?: Double.NaN)
        }

        val quotes = HashMap<String, Pair<Double, Double?>>()
        val cgIds = items.mapNotNull { it.cg }.distinct()
        if (cgIds.isNotEmpty()) {
            try {
                var u = "https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&ids=" +
                    enc(cgIds.joinToString(",")) + "&price_change_percentage=24h"
                if (kCG.isNotBlank()) u += "&x_cg_demo_api_key=" + enc(kCG)
                val a = JSONArray(get(u))
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val ch = if (o.isNull("price_change_percentage_24h")) null else o.getDouble("price_change_percentage_24h")
                    quotes["cg:" + o.getString("id")] = Pair(o.getDouble("current_price"), ch)
                }
            } catch (e: Exception) {
                errors.add("krypto")
            }
        }
        for (i in items.filter { it.cg == null && (it.td != null || it.yf != null) }) {
            val sym = i.yf ?: i.td!!.substringBefore(":")
            try {
                val (code, body) = http("https://query1.finance.yahoo.com/v8/finance/chart/" + enc(sym) + "?range=1d&interval=1d")
                if (code !in 200..299) throw Exception("HTTP $code")
                val m = JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
                val k = toUsd(m.optString("currency", "USD"))
                val p = m.getDouble("regularMarketPrice") * k
                val pcRaw = if (m.has("chartPreviousClose")) m.optDouble("chartPreviousClose") else m.optDouble("previousClose")
                val pc = pcRaw * k
                quotes["td:" + (i.td ?: i.yf)] = Pair(p, if (pc.isNaN() || pc == 0.0) null else (p / pc - 1) * 100)
            } catch (e: Exception) {
                errors.add(i.s)
            }
        }

        val rows = items.map { i ->
            val q = quotes[if (i.cg != null) "cg:" + i.cg else "td:" + (i.td ?: i.yf)]
            Row(i.s, q?.first?.times(rate), q?.second)
        }
        return Result(cur, rows, if (errors.isEmpty()) null else errors.joinToString(", "))
    }
}
