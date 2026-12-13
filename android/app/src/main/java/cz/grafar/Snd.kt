package cz.grafar

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator

/* Zvuky alarmů. Kanál oznámení je tichý, zvuk hrajeme sami, aby šel vybrat a nastavit hlasitost. */
object Snd {
    val KEYS = listOf("def", "beep", "ding", "cash", "alert", "alarm", "none")

    fun get(c: Context): Pair<String, Int> {
        val p = Data.prefs(c)
        return Pair(p.getString("snd", "def") ?: "def", p.getInt("sndVol", 80))
    }

    fun set(c: Context, k: String, vol: Int) {
        Data.prefs(c).edit().putString("snd", if (k in KEYS) k else "def").putInt("sndVol", vol.coerceIn(0, 100)).apply()
    }

    private fun tones(vol: Int, seq: List<Pair<Int, Int>>) {
        val tg = try { ToneGenerator(AudioManager.STREAM_NOTIFICATION, vol) } catch (e: Exception) { return }
        try { for ((t, ms) in seq) { tg.startTone(t, ms); Thread.sleep(ms + 60L) } } catch (e: Exception) { }
        finally { tg.release() }
    }

    private fun ring(c: Context, type: Int, vol: Int, ms: Long) {
        val r = try { RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(type)) } catch (e: Exception) { null } ?: return
        try {
            r.audioAttributes = AudioAttributes.Builder()
                .setUsage(if (type == RingtoneManager.TYPE_ALARM) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            if (android.os.Build.VERSION.SDK_INT >= 28) r.volume = vol / 100f
            r.play(); Thread.sleep(ms); if (type == RingtoneManager.TYPE_ALARM) r.stop()
        } catch (e: Exception) { try { r.stop() } catch (x: Exception) { } }
    }

    /* hraje synchronně (max ~3 s), volat mimo hlavní vlákno */
    fun play(c: Context, k: String = get(c).first, vol: Int = get(c).second) {
        if (vol <= 0) return
        when (k) {
            "none" -> {}
            "beep" -> tones(vol, listOf(ToneGenerator.TONE_PROP_BEEP2 to 400))
            "ding" -> tones(vol, listOf(ToneGenerator.TONE_DTMF_D to 140, ToneGenerator.TONE_DTMF_9 to 380))
            "cash" -> tones(vol, listOf(ToneGenerator.TONE_DTMF_3 to 70, ToneGenerator.TONE_DTMF_6 to 70, ToneGenerator.TONE_DTMF_9 to 70, ToneGenerator.TONE_DTMF_D to 260))
            "alert" -> tones(vol, listOf(ToneGenerator.TONE_CDMA_HIGH_L to 300, ToneGenerator.TONE_CDMA_LOW_L to 300, ToneGenerator.TONE_CDMA_HIGH_L to 300, ToneGenerator.TONE_CDMA_LOW_L to 300))
            "alarm" -> ring(c, RingtoneManager.TYPE_ALARM, vol, 3000)
            else -> ring(c, RingtoneManager.TYPE_NOTIFICATION, vol, 2500)
        }
    }
}
