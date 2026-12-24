package si.andy.avdioteka

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.BookState
import si.andy.avdioteka.data.Chapter
import java.io.File
import java.io.IOException

class Repo(private val app: App) {
    private val dao get() = app.dao

    /** Vprašamo vse vire hkrati; izpad enega ne ustavi drugih. Vrne imena neuspelih. */
    suspend fun searchOnline(query: String): List<String> = coroutineScope {
        app.sources.map { source ->
            async {
                try {
                    val books = source.search(query)
                    if (books.isNotEmpty()) dao.upsert(books)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    source.label
                }
            }
        }.awaitAll().filterNotNull()
    }

    private val ratingLock = Mutex()

    /** Ocene in število poslušanj; enkrat na teden. */
    suspend fun loadRatings(progress: suspend (Int) -> Unit = {}) = ratingLock.withLock {
        val prefs = app.getSharedPreferences("sync", Context.MODE_PRIVATE)
        val fresh = System.currentTimeMillis() - prefs.getLong("ratedAt", 0) < 7 * 24 * 3600_000L
        if (fresh && dao.ratingCount() > 0) return@withLock
        var cursor: String? = null
        var total = 0
        do {
            val (ratings, next) = app.archive.ratings(cursor)
            dao.upsertRatings(ratings)
            total += ratings.size
            cursor = next
            progress(total)
        } while (cursor != null)
        prefs.edit().putLong("ratedAt", System.currentTimeMillis()).apply()
    }

    suspend fun chapters(book: Book, refresh: Boolean = false): List<Chapter> {
        val cached = dao.chapters(book.id)
        if (cached.isNotEmpty() && !refresh) return cached
        val source = app.sources.first { it.key == book.source }
        val fresh = try {
            source.chapters(book)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cached.isNotEmpty()) return cached
            throw e
        }
        if (fresh.isEmpty()) {
            if (cached.isNotEmpty()) return cached
            throw IOException("Ta knjiga nima predvajljivih datotek")
        }
        val old = cached.associateBy { it.url }
        val merged = fresh.map { it.copy(localPath = it.localPath ?: old[it.url]?.localPath) }
        dao.deleteChapters(book.id)
        dao.insertChapters(merged)
        return merged
    }

    suspend fun addRss(url: String) {
        val book = app.rss.add(url)
        dao.upsert(listOf(book))
        chapters(book, refresh = true)
        toggleFavorite(book.id, true)
    }

    suspend fun scanLocal(): Int {
        val found = app.local.scan()
        dao.upsert(found.map { it.first })
        found.forEach { (book, chapters) ->
            dao.deleteChapters(book.id)
            dao.insertChapters(chapters)
        }
        return found.size
    }

    suspend fun toggleFavorite(id: String, value: Boolean) {
        val s = dao.state(id) ?: BookState(id)
        dao.saveState(s.copy(favorite = value))
    }

    suspend fun setFinished(id: String, value: Boolean) {
        val s = dao.state(id) ?: BookState(id)
        dao.saveState(s.copy(finished = value, lastPlayed = if (s.lastPlayed == 0L) System.currentTimeMillis() else s.lastPlayed))
    }

    fun bookDir(id: String) = File(app.getExternalFilesDir(null) ?: app.filesDir, "books/" + Integer.toHexString(id.hashCode()))

    suspend fun removeDownload(id: String) {
        bookDir(id).deleteRecursively()
        dao.chapters(id).forEach { dao.setLocalPath(id, it.idx, null) }
    }
}
