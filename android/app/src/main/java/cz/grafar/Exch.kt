package cz.grafar

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/* Binance a OKX: jen čtení zůstatků. Klíče leží jen v soukromém úložišti aplikace v telefonu, do WebView se secret nevrací. */
object Exch {
    private fun p(c: Context) = c.getSharedPreferences("grafar_keys", Context.MODE_PRIVATE)

    fun save(c: Context, ex: String, key: String, secret: String, pass: String) {
        p(c).edit().putString("$ex.k", key.trim()).putString("$ex.s", secret.trim()).putString("$ex.p", pass.trim()).apply()
    }
    fun clear(c: Context, ex: String) { p(c).edit().remove("$ex.k").remove("$ex.s").remove("$ex.p").apply() }
    fun has(c: Context, ex: String): Boolean = !p(c).getString("$ex.k", null).isNullOrBlank()
    fun keyHint(c: Context, ex: String): String = p(c).getString("$ex.k", "")!!.let { if (it.length > 8) it.take(4) + "…" + it.takeLast(4) else "" }

    private fun hmac(secret: String, msg: String): ByteArray {
        val m = Mac.getInstance("HmacSHA256"); m.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")); return m.doFinal(msg.toByteArray())
    }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun call(url: String, method: String, headers: Map<String, String>, body: String? = null): Pair<Int, String> {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10000; con.readTimeout = 15000; con.requestMethod = method
        for ((k, v) in headers) con.setRequestProperty(k, v)
        if (body != null) { con.doOutput = true; con.outputStream.use { it.write(body.toByteArray()) } }
        try {
            val code = con.responseCode
            val st = if (code < 400) con.inputStream else con.errorStream
            return Pair(code, st?.bufferedReader()?.use { it.readText() } ?: "")
        } finally { con.disconnect() }
    }

    /* vrací {"ok":true,"bal":{"BTC":0.1,...}} nebo {"ok":false,"err":"..."} */
    fun balances(c: Context, ex: String): String {
        val k = p(c).getString("$ex.k", null); val s = p(c).getString("$ex.s", null); val ps = p(c).getString("$ex.p", "") ?: ""
        if (k.isNullOrBlank() || s.isNullOrBlank()) return JSONObject().put("ok", false).put("err", "chybí klíč").toString()
        val bal = HashMap<String, Double>()
        fun add(a: String, v: Double) { if (v > 0) bal[a] = (bal[a] ?: 0.0) + v }
        try {
            if (ex == "binance") {
                val h = mapOf("X-MBX-APIKEY" to k)
                fun signed(path: String, method: String = "GET"): Pair<Int, String> {
                    val q = "timestamp=" + System.currentTimeMillis() + "&recvWindow=10000"
                    return call("https://api.binance.com$path?$q&signature=" + hex(hmac(s, q)), method, h)
                }
                val (code, body) = signed("/api/v3/account")
                if (code !in 200..299) return err("Binance $code: " + msg(body))
                val a = JSONObject(body).getJSONArray("balances")
                for (i in 0 until a.length()) { val o = a.getJSONObject(i); add(o.getString("asset"), o.optString("free").toDoubleOrNull()?.plus(o.optString("locked").toDoubleOrNull() ?: 0.0) ?: 0.0) }
                // peněženka Funding (nepovinné, když chybí oprávnění, přeskočí se)
                try {
                    val (c2, b2) = signed("/sapi/v1/asset/get-funding-asset", "POST")
                    if (c2 in 200..299) { val f = JSONArray(b2); for (i in 0 until f.length()) { val o = f.getJSONObject(i); add(o.getString("asset"), (o.optString("free").toDoubleOrNull() ?: 0.0) + (o.optString("locked").toDoubleOrNull() ?: 0.0)) } }
                } catch (e: Exception) { }
            } else if (ex == "okx") {
                var base = p(c).getString("okx.base", "https://www.okx.com")!!
                fun get(path: String): Pair<Int, String> {
                    val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US); f.timeZone = TimeZone.getTimeZone("UTC")
                    val ts = f.format(Date())
                    val sign = android.util.Base64.encodeToString(hmac(s, ts + "GET" + path), android.util.Base64.NO_WRAP)
                    return call(base + path, "GET", mapOf("OK-ACCESS-KEY" to k, "OK-ACCESS-SIGN" to sign, "OK-ACCESS-TIMESTAMP" to ts, "OK-ACCESS-PASSPHRASE" to ps, "Content-Type" to "application/json"))
                }
                var (code, body) = get("/api/v5/account/balance")
                var j = try { JSONObject(body) } catch (e: Exception) { null }
                // účty z EU (EEA) mají API na eea.okx.com, zkusí se automaticky
                if (code !in 200..299 || j == null || j.optString("code") != "0") {
                    for (b in listOf("https://eea.okx.com", "https://www.okx.com", "https://us.okx.com").filter { it != base }) {
                        base = b
                        val r = get("/api/v5/account/balance"); val jj = try { JSONObject(r.second) } catch (e: Exception) { null }
                        if (r.first in 200..299 && jj != null && jj.optString("code") == "0") { code = r.first; body = r.second; j = jj; p(c).edit().putString("okx.base", b).apply(); break }
                    }
                }
                if (code !in 200..299 || j == null || j.optString("code") != "0") return err("OKX $code: " + msg(body))
                val d = j.getJSONArray("data")
                for (i in 0 until d.length()) { val det = d.getJSONObject(i).optJSONArray("details") ?: continue
                    for (x in 0 until det.length()) { val o = det.getJSONObject(x); add(o.getString("ccy"), o.optString("eq").toDoubleOrNull() ?: 0.0) } }
                try {
                    val (c2, b2) = get("/api/v5/asset/balances")
                    val j2 = JSONObject(b2)
                    if (c2 in 200..299 && j2.optString("code") == "0") { val f = j2.getJSONArray("data"); for (i in 0 until f.length()) { val o = f.getJSONObject(i); add(o.getString("ccy"), o.optString("bal").toDoubleOrNull() ?: 0.0) } }
                } catch (e: Exception) { }
            } else return err("neznámá burza")
        } catch (e: Exception) { return err("spojení: " + e.message) }
        val o = JSONObject(); for ((a, v) in bal) o.put(a, v)
        Log.add(c, "burza $ex: " + bal.size + " měn")
        return JSONObject().put("ok", true).put("bal", o).toString()
    }
    private fun err(m: String) = JSONObject().put("ok", false).put("err", m.take(200)).toString()
    private fun msg(b: String) = try { val j = JSONObject(b); j.optString("msg", j.optString("message", b)) } catch (e: Exception) { b.take(120) }
}
