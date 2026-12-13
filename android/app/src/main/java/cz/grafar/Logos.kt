package cz.grafar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/* Ikony do widgetu: stáhne jednou, zmenší na kolečko a uloží do soukromé složky aplikace. */
object Logos {
    private const val SIZE = 72
    private fun key(u: String) = Integer.toHexString(u.hashCode())

    fun get(c: Context, url: String?, url2: String?): Bitmap? {
        for (u in listOfNotNull(url, url2)) {
            if (u.startsWith("data:image/png;base64,")) {
                try {
                    val b = android.util.Base64.decode(u.substringAfter(","), android.util.Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(b, 0, b.size)?.let { return Bitmap.createScaledBitmap(it, SIZE, SIZE, true) }
                } catch (e: Exception) { }
                continue
            }
            if (!u.startsWith("https://")) continue
            val dir = File(c.filesDir, "logos").apply { mkdirs() }
            val f = File(dir, key(u) + ".png")
            val fail = File(dir, key(u) + ".fail")
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { return it }
            if (fail.exists() && System.currentTimeMillis() - fail.lastModified() < 24 * 3600_000L) continue
            try {
                val con = URL(u).openConnection() as HttpURLConnection
                con.connectTimeout = 8000
                con.readTimeout = 10000
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                val bytes = try {
                    if (con.responseCode !in 200..299) throw Exception("HTTP " + con.responseCode)
                    con.inputStream.use { it.readBytes() }
                } finally { con.disconnect() }
                val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw Exception("není obrázek")
                val out = round(src)
                f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                return out
            } catch (e: Exception) {
                try { fail.writeText(e.message ?: "") } catch (e2: Exception) { }
                Log.add(c, "widget: ikona " + URL(u).host + " chyba: " + e.message)
            }
        }
        return null
    }

    private fun round(src: Bitmap): Bitmap {
        val sc = Bitmap.createScaledBitmap(src, SIZE, SIZE, true)
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val r = SIZE / 2f
        cv.drawCircle(r, r, r, bg)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(sc, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        cv.drawCircle(r, r, r, p)
        return out
    }
}
