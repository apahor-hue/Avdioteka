package si.andy.avdioteka.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import si.andy.avdioteka.App
import si.andy.avdioteka.sources.http
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Katalog se polni v ozadju; ob prekinitvi nadaljuje, kjer je ostal. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val prefs = app.getSharedPreferences("sync", Context.MODE_PRIVATE)
        return try {
            // Najprej ocene, da se takoj vidi, kaj je dobro.
            if (app.dao.ratingCount() == 0 || System.currentTimeMillis() - prefs.getLong("ratedAt", 0) > TimeUnit.DAYS.toMillis(7)) {
                var cursor: String? = null
                var total = 0
                do {
                    val (ratings, next) = app.archive.ratings(cursor)
                    app.dao.upsertRatings(ratings)
                    total += ratings.size
                    cursor = next
                    setProgress(workDataOf("text" to "Ocene: $total"))
                } while (cursor != null)
                prefs.edit().putLong("ratedAt", System.currentTimeMillis()).apply()
            }
            // Internet Archive: najbolj priljubljeni, hitro da nekaj za brskanje.
            for (page in 1..10) {
                val books = app.archive.page(page, 200)
                if (books.isEmpty()) break
                app.dao.upsert(books)
                setProgress(workDataOf("text" to "Internet Archive: stran $page"))
            }
            val since = prefs.getLong("since2", 0)
            val started = System.currentTimeMillis() / 1000
            var offset = prefs.getInt("offset2", 0)
            while (true) {
                val books = app.librivox.page(offset, 100, since)
                if (books.isEmpty()) break
                app.dao.upsert(books)
                offset += 100
                prefs.edit().putInt("offset2", offset).apply()
                setProgress(workDataOf("text" to "LibriVox: $offset knjig"))
                delay(300)
            }
            prefs.edit().putInt("offset2", 0).putLong("since2", started).apply()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val NAME = "sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).build())
            wm.enqueueUniquePeriodicWork("sync-weekly", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(7, TimeUnit.DAYS)
                    .setInitialDelay(7, TimeUnit.DAYS).setConstraints(constraints).build())
        }

        /** Ročno: tudi prek mobilnih podatkov. */
        fun now(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).build())
        }
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val id = inputData.getString("id") ?: return Result.failure()
        val book = app.dao.get(id) ?: return Result.failure()
        return try {
            val chapters = app.repo.chapters(book)
            val dir = app.repo.bookDir(id).apply { mkdirs() }
            chapters.forEachIndexed { i, ch ->
                if (ch.localPath == null) {
                    notify(book.title, i, chapters.size)
                    val file = File(dir, "%04d.mp3".format(ch.idx))
                    fetch(ch.url, file)
                    app.dao.setLocalPath(id, ch.idx, file.absolutePath)
                }
                setProgress(workDataOf("done" to i + 1, "total" to chapters.size))
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }

    private suspend fun fetch(url: String, target: File) = withContext(Dispatchers.IO) {
        val part = File(target.path + ".part")
        val have = part.length()
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        http.newCall(request).execute().use { r ->
            if (r.code == 416) { part.delete(); throw IOException("Ponovi prenos") }
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            FileOutputStream(part, r.code == 206).use { out ->
                val input = r.body!!.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
        if (!part.renameTo(target)) throw IOException("Datoteke ni mogoče shraniti")
    }

    private suspend fun notify(title: String, done: Int, total: Int) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("download", "Prenosi", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, "download")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText("${done + 1} / $total")
            .setProgress(total, done, false).setOngoing(true).build()
        val nid = id.hashCode()
        val info = if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(nid, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(nid, n)
        // Android lahko zavrne prednostno storitev iz ozadja; prenos teče naprej brez nje.
        try { setForeground(info) } catch (e: IllegalStateException) { }
    }

    companion object {
        fun name(id: String) = "download:$id"

        fun start(context: Context, id: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(name(id), ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setInputData(workDataOf("id" to id))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build())
        }

        fun cancel(context: Context, id: String) = WorkManager.getInstance(context).cancelUniqueWork(name(id))
    }
}
