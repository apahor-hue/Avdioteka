package si.andy.avdioteka.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import si.andy.avdioteka.App
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.download.DownloadWorker
import si.andy.avdioteka.download.SyncWorker
import si.andy.avdioteka.player.PlayerConnection
import si.andy.avdioteka.sources.Review
import si.andy.avdioteka.sources.bookRating

data class Filter(val query: String = "", val genre: String = "", val language: String = "", val source: String = "", val sort: String = "popular")

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    val dao = app.dao
    val player = PlayerConnection(app, viewModelScope)
    val sources = app.sources.map { it.key to it.label }

    val filter = MutableStateFlow(Filter())
    val searching = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    val feeds = MutableStateFlow(app.rss.feeds())

    val results = filter.flatMapLatest { f ->
        val words = f.query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        if (words.isEmpty()) dao.browse(f.genre, f.language, f.source, f.sort)
        else dao.search(words.joinToString(" ") { "${it.lowercase()}*" }, f.query.trim(), f.genre, f.language, f.source, f.sort)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val count = dao.count().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val rated = dao.ratedCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val languages = dao.languages().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history = dao.history().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val favorites = dao.favorites().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val downloaded = dao.downloaded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncText = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(SyncWorker.NAME).map { list ->
        val info = list.firstOrNull()
        when (info?.state) {
            WorkInfo.State.RUNNING -> info.progress.getString("text") ?: "Nalagam katalog…"
            WorkInfo.State.ENQUEUED -> "Katalog čaka na Wi-Fi ali nov poskus"
            WorkInfo.State.FAILED -> "Nalaganje kataloga ni uspelo"
            else -> ""
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    init {
        // Takoj ob zagonu, ne glede na to, kdaj sistem požene opravilo v ozadju.
        viewModelScope.launch { quietly { app.repo.loadRatings() } }
        viewModelScope.launch {
            filter.map { it.query.trim() }.distinctUntilChanged().debounce(600).collectLatest { q ->
                if (q.length < 3) return@collectLatest
                searching.value = true
                try {
                    val failed = app.repo.searchOnline(q)
                    if (failed.isNotEmpty()) message.value = "Ni odgovora: ${failed.joinToString()}"
                } finally {
                    searching.value = false
                }
            }
        }
    }

    private fun run(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message.value = e.message ?: "Napaka"
        }
    }

    fun rating(archiveId: String) = dao.watchRating(archiveId)

    suspend fun reviews(book: Book): List<Review> = quietly {
        if (book.archiveId.isBlank()) emptyList() else app.archive.reviews(book.archiveId)
    } ?: emptyList()

    suspend fun readersRating(book: Book): Pair<Double, Int>? = quietly { bookRating(book.title, book.author) }

    /** Ocene so dodatek: če strežnik ne odgovori, jih preprosto ne pokažemo. */
    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    fun loadChapters(book: Book) = run { app.repo.chapters(book) }

    /** chapter = null nadaljuje, kjer si ostal. */
    fun play(book: Book, chapter: Int? = null) = run {
        val chapters = app.repo.chapters(book)
        val state = dao.state(book.id)
        val resume = chapter == null && state != null && !state.finished
        val index = chapter ?: if (resume) state!!.chapterIdx else 0
        // Nekaj sekund nazaj, da lažje ujameš nit.
        val position = if (resume) (state!!.positionMs - 3000).coerceAtLeast(0) else 0
        player.play(book, chapters, index, position)
    }

    fun favorite(id: String, value: Boolean) = run { app.repo.toggleFavorite(id, value) }
    fun finished(id: String, value: Boolean) = run { app.repo.setFinished(id, value) }
    fun download(id: String) { DownloadWorker.start(app, id) }
    fun removeDownload(id: String) = run { DownloadWorker.cancel(app, id); app.repo.removeDownload(id) }
    fun downloadWork(id: String) = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(DownloadWorker.name(id))
    fun sync() { SyncWorker.now(app) }

    fun addRss(url: String) = run {
        app.repo.addRss(url)
        feeds.value = app.rss.feeds()
        message.value = "Dodano med priljubljene"
    }

    fun removeRss(url: String) { app.rss.remove(url); feeds.value = app.rss.feeds() }
    val hasFolder get() = app.local.hasFolder
    fun folder(uri: Uri) = run { app.local.setFolder(uri); scan() }
    fun scan() = run { message.value = "Najdenih knjig: ${app.repo.scanLocal()}" }
}
