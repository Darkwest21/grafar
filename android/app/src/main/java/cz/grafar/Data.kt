package cz.grafar

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Item(val s: String, val cg: String?, val td: String?)
data class Row(val s: String, val price: Double?, val change: Double?)
data class Result(val cur: String, val rows: List<Row>, val error: String?)

object Data {
    private const val DEFAULT = """{"cur":"CZK","kTD":"","kCG":"","items":[
        {"s":"BTC","cg":"bitcoin"},{"s":"ETH","cg":"ethereum"},
        {"s":"XAU","cg":"pax-gold"},{"s":"XAG","cg":"kinesis-silver"}]}"""

    fun prefs(c: Context) = c.getSharedPreferences("grafar", Context.MODE_PRIVATE)

    fun saveConfig(c: Context, json: String): Boolean {
        val old = prefs(c).getString("config", null)
        if (old == json) return false
        prefs(c).edit().putString("config", json).apply()
        return true
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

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
            .map { Item(it.optString("s", "?"), opt(it, "cg"), opt(it, "td")) }
            .take(8)
        val errors = mutableListOf<String>()

        var rate = 1.0
        if (cur != "USD") {
            try {
                val r = JSONObject(get("https://api.frankfurter.dev/v1/latest?base=USD&symbols=$cur"))
                rate = r.getJSONObject("rates").getDouble(cur)
            } catch (e: Exception) {
                rate = Double.NaN
                errors.add("kurz")
            }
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
        val tdSyms = items.mapNotNull { it.td }.distinct()
        if (tdSyms.isNotEmpty() && kTD.isNotBlank()) {
            try {
                val body = JSONObject(get("https://api.twelvedata.com/quote?symbol=" +
                    enc(tdSyms.joinToString(",")) + "&apikey=" + enc(kTD)))
                for (s in tdSyms) {
                    val o = if (tdSyms.size == 1) body else body.optJSONObject(s) ?: continue
                    val close = o.optString("close", "").toDoubleOrNull() ?: continue
                    quotes["td:$s"] = Pair(close, o.optString("percent_change", "").toDoubleOrNull())
                }
            } catch (e: Exception) {
                errors.add("akcie")
            }
        }

        val rows = items.map { i ->
            val q = quotes[if (i.cg != null) "cg:" + i.cg else "td:" + i.td]
            Row(i.s, q?.first?.times(rate), q?.second)
        }
        return Result(cur, rows, if (errors.isEmpty()) null else errors.joinToString(", "))
    }
}
