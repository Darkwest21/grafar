package cz.grafar

import android.app.job.JobParameters
import android.app.job.JobService

/* Konec 30s odpočtu ⟳ ve widgetu. Plánovač úloh spustí tuhle úlohu přesně po odpočtu,
   takže příjem vysílání nemusí čekat (dlouhé čekání mohlo způsobit „Aplikace nereaguje“). */
class CoolJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        GrafarWidget.coolState(applicationContext)
        return false
    }
    override fun onStopJob(params: JobParameters?): Boolean = false
}
