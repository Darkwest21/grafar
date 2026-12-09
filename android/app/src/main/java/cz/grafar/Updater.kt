package cz.grafar

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    fun canInstall(a: Activity): Boolean =
        Build.VERSION.SDK_INT < 26 || a.packageManager.canRequestPackageInstalls()

    fun openPermission(a: Activity) {
        a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
    }

    /** Stáhne APK do soukromé složky aplikace, předá ho systémovému instalátoru a soubor hned smaže. */
    fun run(a: Activity, url: String, msg: (String) -> Unit) {
        val f = File(a.cacheDir, "update.apk")
        try {
            var con = URL(url).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = true
            con.connectTimeout = 15000
            con.readTimeout = 30000
            var hops = 0
            while (con.responseCode in 300..399 && hops < 5) {
                val loc = con.getHeaderField("Location") ?: break
                con.disconnect()
                con = URL(URL(url), loc).openConnection() as HttpURLConnection
                hops++
            }
            if (con.responseCode !in 200..299) throw Exception("HTTP " + con.responseCode)
            val total = con.contentLengthLong
            var done = 0L
            var last = -1
            con.inputStream.use { inp ->
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p / 10 != last / 10) { last = p; msg("Stahuji novou verzi… $p %") }
                        }
                    }
                }
            }
            con.disconnect()
            msg("Připravuji instalaci…")
            val pi = a.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(a.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val sid = pi.createSession(params)
            pi.openSession(sid).use { s ->
                s.openWrite("grafar.apk", 0, f.length()).use { out ->
                    f.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pend = PendingIntent.getBroadcast(a, sid,
                    Intent(a, InstallReceiver::class.java).setPackage(a.packageName), flags)
                s.commit(pend.intentSender)
            }
            msg("Potvrď v okně Androidu Aktualizovat. Seznam a nastavení zůstanou.")
        } catch (e: Exception) {
            msg("Aktualizace se nepovedla (" + (e.message ?: "chyba") + "). Zkus to znovu.")
        } finally {
            f.delete()
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { c.startActivity(confirm) } catch (e: Exception) { }
            }
            else -> { }
        }
    }
}
