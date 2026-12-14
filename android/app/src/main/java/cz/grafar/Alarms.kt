package cz.grafar

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/* Cenové alarmy: kontrola na pozadí přes AlarmManager (nepřesně, zhruba každých 15–30 min, bez zvláštního oprávnění).
   Každý alarm se spustí jen jednou, pak se označí jako odpálený. */
object Alarms {
    private const val CH = "alarmy2"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun list(c: Context): JSONArray = try {
        JSONObject(Data.prefs(c).getString("config", "{}")!!).optJSONArray("alarms") ?: JSONArray()
    } catch (e: Exception) { JSONArray() }

    private fun fired(c: Context): MutableSet<String> = HashSet(Data.prefs(c).getStringSet("fired", emptySet()) ?: emptySet())
    fun firedJson(c: Context): String = JSONArray(fired(c).toList()).toString()

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(c, 10, Intent(c, AlarmReceiver::class.java).setAction("cz.grafar.ALARM_CHECK"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val f = fired(c)
        var active = 0
        val a = list(c)
        for (i in 0 until a.length()) { val o = a.getJSONObject(i); if (o.optInt("rep", 0) > 0 || !f.contains(o.optString("id"))) active++ }
        if (active == 0) { am.cancel(pi); return }
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000L,
            AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi)
    }

    private fun fmt(v: Double, cur: String): String {
        val f = NumberFormat.getCurrencyInstance(Locale("cs", "CZ"))
        try { f.currency = Currency.getInstance(cur) } catch (e: Exception) { }
        f.maximumFractionDigits = if (Math.abs(v) >= 1000) 0 else if (Math.abs(v) >= 1) 2 else 6
        return f.format(v)
    }

    fun notify(c: Context, id: Int, title: String, text: String) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        try { nm.deleteNotificationChannel("alarmy") } catch (e: Exception) { }
        nm.createNotificationChannel(NotificationChannel(CH, "Cenové alarmy", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(true)
        })
        val open = PendingIntent.getActivity(c, 20, Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(c, CH)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { nm.notify(id, n) } catch (e: SecurityException) { Log.add(c, "alarm: oznámení není povolené") }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) Thread { Snd.play(c) }.start() else Snd.play(c)
    }

    /* opakované alarmy: čas posledního upozornění (id → ms) */
    private fun lastMap(c: Context): JSONObject = try { JSONObject(Data.prefs(c).getString("alast", "{}")!!) } catch (e: Exception) { JSONObject() }
    fun lastJson(c: Context): String = lastMap(c).toString()
    @Synchronized
    fun markLast(c: Context, id: String) {
        val m = lastMap(c); m.put(id, System.currentTimeMillis())
        Data.prefs(c).edit().putString("alast", m.toString()).apply()
    }
    /* jednorázový → vypnout; opakovaný → jen zapsat čas */
    private fun fire(c: Context, o: JSONObject) {
        val id = o.optString("id")
        if (o.optInt("rep", 0) > 0) markLast(c, id) else markFired(c, id)
    }
    private fun waiting(o: JSONObject, last: JSONObject): Boolean {
        val rep = o.optInt("rep", 0); if (rep <= 0) return false
        val l = maxOf(last.optLong(o.optString("id"), 0L), o.optLong("last", 0L))
        return System.currentTimeMillis() - l < rep * 60_000L
    }

    fun markFired(c: Context, id: String) {
        val f = fired(c); f.add(id)
        Data.prefs(c).edit().putStringSet("fired", f).apply()
    }

    /* cena v USD (krypto CoinGecko, záloha a akcie Yahoo) */
    private fun usd(c: Context, o: JSONObject, rates: Map<String, Double>): Double? {
        val cg = o.optString("cg").takeIf { it.isNotBlank() && it != "null" }
        val s = o.optString("s")
        if (cg != null) {
            try {
                val (code, body) = Data.http("https://api.coingecko.com/api/v3/simple/price?vs_currencies=usd&ids=" + enc(cg))
                if (code in 200..299) JSONObject(body).optJSONObject(cg)?.optDouble("usd")?.takeIf { !it.isNaN() }?.let { return it }
            } catch (e: Exception) { }
        }
        val sym = when {
            cg != null -> when (s.uppercase()) { "XAU" -> "GC=F"; "XAG" -> "SI=F"; else -> s.uppercase() + "-USD" }
            else -> (o.optString("yf").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("td").substringBefore(":"))
        }
        return try {
            val (code, body) = Data.http("https://query1.finance.yahoo.com/v8/finance/chart/" + enc(sym) + "?range=1d&interval=1d")
            if (code !in 200..299) return null
            val m = JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
            val p = m.getDouble("regularMarketPrice")
            when (val cur = m.optString("currency", "USD")) {
                "USD" -> p
                "GBp", "GBX" -> p / 100.0 / (rates["GBP"] ?: return null)
                else -> p / (rates[cur] ?: return null)
            }
        } catch (e: Exception) { null }
    }

    /* změna v % za libovolnou dobu (v hodinách): krypto z CoinGecko market_chart, jinak Yahoo */
    private fun changeHrs(o: JSONObject, hrs: Double): Double? {
        val secs = (hrs * 3600).toLong()
        val cg = o.optString("cg").takeIf { it.isNotBlank() && it != "null" }
        if (cg != null) try {
            val days = Math.max(1L, Math.ceil(hrs / 24.0).toLong() + 1)
            val (code, body) = Data.http("https://api.coingecko.com/api/v3/coins/" + enc(cg) + "/market_chart?vs_currency=usd&days=" + days)
            if (code in 200..299) {
                val a = JSONObject(body).getJSONArray("prices")
                if (a.length() > 1) {
                    val last = a.getJSONArray(a.length() - 1)
                    val target = last.getLong(0) - secs * 1000
                    var base = Double.NaN
                    for (i in 0 until a.length()) { val x = a.getJSONArray(i); if (x.getLong(0) > target) break; base = x.getDouble(1) }
                    if (base.isNaN()) base = a.getJSONArray(0).getDouble(1)
                    if (base > 0) return (last.getDouble(1) / base - 1) * 100
                }
            }
        } catch (e: Exception) { }
        val s = o.optString("s")
        val sym = when {
            cg != null -> when (s.uppercase()) { "XAU" -> "GC=F"; "XAG" -> "SI=F"; else -> s.uppercase() + "-USD" }
            else -> (o.optString("yf").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("td").substringBefore(":"))
        }
        val q = when {
            secs <= 24 * 3600L -> "range=5d&interval=15m"
            secs <= 7 * 86400L -> "range=1mo&interval=1h"
            secs <= 150 * 86400L -> "range=6mo&interval=1d"
            secs <= 4 * 365 * 86400L -> "range=5y&interval=1d"
            else -> "range=max&interval=1wk"
        }
        return try {
            val (code, body) = Data.http("https://query1.finance.yahoo.com/v8/finance/chart/" + enc(sym) + "?" + q)
            if (code !in 200..299) return null
            val r = JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0)
            val p = r.getJSONObject("meta").getDouble("regularMarketPrice")
            val ts = r.getJSONArray("timestamp")
            val cl = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
            val target = ts.getLong(ts.length() - 1) - secs
            var base = Double.NaN
            for (i in 0 until ts.length()) { if (ts.getLong(i) > target) break; if (!cl.isNull(i)) base = cl.getDouble(i) }
            if (base.isNaN()) for (i in 0 until cl.length()) if (!cl.isNull(i)) { base = cl.getDouble(i); break }
            if (base > 0) (p / base - 1) * 100 else null
        } catch (e: Exception) { null }
    }

    private fun hrsText(h: Double): String {
        if (h >= 24 && h % 24 == 0.0) { val d = (h / 24).toLong(); return "$d " + (if (d == 1L) "den" else if (d in 2..4) "dny" else "dní") }
        val n = if (h % 1 == 0.0) h.toLong().toString() else String.format(Locale("cs", "CZ"), "%.1f", h)
        return "$n " + (if (h == 1.0) "hodinu" else if (h in 2.0..4.0 && h % 1 == 0.0) "hodiny" else "hodin")
    }

    /* změna v % za období h/d/w/m/y */
    private fun change(o: JSONObject, win: String): Double? {
        val cg = o.optString("cg").takeIf { it.isNotBlank() && it != "null" }
        val s = o.optString("s")
        if (cg != null) {
            try {
                val (code, body) = Data.http("https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&price_change_percentage=1h,24h,7d,30d,1y&ids=" + enc(cg))
                if (code in 200..299) {
                    val a = JSONArray(body)
                    if (a.length() > 0) {
                        val f = when (win) { "h" -> "1h"; "w" -> "7d"; "m" -> "30d"; "y" -> "1y"; else -> "24h" }
                        val x = a.getJSONObject(0).optDouble("price_change_percentage_${f}_in_currency")
                        if (!x.isNaN()) return x
                    }
                }
            } catch (e: Exception) { }
        }
        val sym = when {
            cg != null -> when (s.uppercase()) { "XAU" -> "GC=F"; "XAG" -> "SI=F"; else -> s.uppercase() + "-USD" }
            else -> (o.optString("yf").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("td").substringBefore(":"))
        }
        return try { Data.yahoo(sym, win).change } catch (e: Exception) { null }
    }

    private val checking = java.util.concurrent.atomic.AtomicBoolean(false)

    /* jen jedna kontrola alarmů najednou (pozadí i aplikace) */
    fun check(c: Context) {
        if (!checking.compareAndSet(false, true)) return
        try { checkNow(c) } finally { checking.set(false) }
    }

    private fun checkNow(c: Context) {
        val a = list(c)
        val f = fired(c)
        val last = lastMap(c)
        val todo = (0 until a.length()).map { a.getJSONObject(it) }.filter { (it.optInt("rep", 0) > 0 || !f.contains(it.optString("id"))) && !waiting(it, last) }
        if (todo.isEmpty()) { schedule(c); return }
        val rates = HashMap<String, Double>(); rates["USD"] = 1.0
        try {
            val r = JSONObject(Data.http("https://api.frankfurter.dev/v1/latest?base=USD").second).getJSONObject("rates")
            for (k in r.keys()) rates[k] = r.getDouble(k)
        } catch (e: Exception) {
            try { val r = JSONObject(Data.prefs(c).getString("rates", "{}")!!); for (k in r.keys()) rates[k] = r.getDouble(k) } catch (e2: Exception) { }
        }
        val cache = HashMap<String, Double?>()
        for (o in todo) {
            if (o.optString("kind") == "c") {
                val hrs = o.optDouble("hrs")
                val ch = (if (!hrs.isNaN() && hrs > 0) changeHrs(o, hrs) else change(o, o.optString("win", "d"))) ?: continue
                val pct = o.optDouble("pct")
                val up = o.optString("dir") == "a"
                if (pct.isNaN()) continue
                if ((up && ch >= pct) || (!up && ch <= -pct)) {
                    val id = o.optString("id")
                    fire(c, o)
                    val wl = if (!hrs.isNaN() && hrs > 0) hrsText(hrs) else when (o.optString("win")) { "h" -> "hodinu"; "w" -> "týden"; "m" -> "měsíc"; "y" -> "rok"; else -> "den" }
                    val chs = String.format(Locale("cs", "CZ"), "%+.1f %%", ch)
                    Log.add(c, "alarm: ${o.optString("s")} změna $chs za $wl")
                    notify(c, id.hashCode(), "${o.optString("s")} ${if (up) "stoupl" else "klesl"} o ${String.format(Locale("cs", "CZ"), "%.1f %%", Math.abs(ch))} za $wl",
                        "Hranice byla ${if (up) "+" else "−"}${String.format(Locale("cs", "CZ"), "%.1f", pct)} %" + (o.optString("n").takeIf { it.isNotBlank() && it != "null" }?.let { " · $it" } ?: ""))
                }
                continue
            }
            val key = o.optString("cg") + "|" + o.optString("td") + "|" + o.optString("yf") + "|" + o.optString("s")
            val u = cache.getOrPut(key) { usd(c, o, rates) } ?: continue
            val cur = o.optString("cur", "USD")
            val k = rates[cur] ?: continue
            val price = u * k
            val lim = o.optDouble("p")
            val above = o.optString("dir") == "a"
            if (lim.isNaN()) continue
            if ((above && price >= lim) || (!above && price <= lim)) {
                val id = o.optString("id")
                fire(c, o)
                Log.add(c, "alarm: ${o.optString("s")} ${if (above) "nad" else "pod"} ${fmt(lim, cur)} (cena ${fmt(price, cur)})")
                notify(c, id.hashCode(), "${o.optString("s")} je ${if (above) "nad" else "pod"} ${fmt(lim, cur)}",
                    "Aktuální cena ${fmt(price, cur)}" + (o.optString("n").takeIf { it.isNotBlank() && it != "null" }?.let { " · $it" } ?: ""))
            }
        }
        schedule(c)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { Alarms.check(context.applicationContext) } catch (e: Exception) { Log.add(context, "alarm: chyba " + e.message) }
            finally { pending.finish() }
        }.start()
    }
}
