package si.andy.avdioteka

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import si.andy.avdioteka.data.Db
import si.andy.avdioteka.download.SyncWorker
import si.andy.avdioteka.sources.*

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val dao by lazy { Db.create(this).dao() }
    val librivox = LibriVox()
    val archive = Archive()
    val rss by lazy { Rss(this) }
    val local by lazy { Local(this) }
    val sources: List<Source> by lazy { listOf(librivox, archive, rss, local) }
    val repo by lazy { Repo(this) }

    override fun onCreate() {
        super.onCreate()
        SyncWorker.schedule(this)
    }
}
