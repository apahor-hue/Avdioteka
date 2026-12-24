package si.andy.avdioteka.sources

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.Chapter

/** Tvoje datoteke: vsaka mapa z zvokom je knjiga, nadmapa je avtor. */
class Local(private val context: Context) : Source {
    override val key = "local"
    override val label = "Moje datoteke"
    private val prefs = context.getSharedPreferences("local", Context.MODE_PRIVATE)
    private val audio = setOf("mp3", "m4a", "m4b", "ogg", "opus", "flac", "aac", "wav")
    private fun DocumentFile.isAudio() = name.orEmpty().substringAfterLast('.').lowercase() in audio

    val hasFolder get() = prefs.getString("tree", null) != null

    fun setFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString("tree", uri.toString()).apply()
    }

    suspend fun scan(): List<Pair<Book, List<Chapter>>> = withContext(Dispatchers.IO) {
        val tree = prefs.getString("tree", null) ?: return@withContext emptyList()
        val root = DocumentFile.fromTreeUri(context, Uri.parse(tree)) ?: return@withContext emptyList()
        val found = mutableListOf<Pair<Book, List<Chapter>>>()
        fun walk(dir: DocumentFile, parent: String, depth: Int) {
            val children = dir.listFiles()
            val files = children.filter { it.isFile && it.isAudio() }
                .sortedWith { a, b -> NaturalOrder.compare(a.name.orEmpty(), b.name.orEmpty()) }
            if (files.isNotEmpty()) {
                val id = "$key:${dir.uri}"
                val book = Book(id, key, dir.uri.toString(), dir.name ?: "Knjiga", parent)
                found += book to files.mapIndexed { i, f ->
                    Chapter(id, i, f.name.orEmpty().substringBeforeLast('.'), f.uri.toString(), localPath = f.uri.toString())
                }
            }
            if (depth < 4) children.filter { it.isDirectory }.forEach {
                walk(it, if (depth == 0) "" else dir.name.orEmpty(), depth + 1)
            }
        }
        walk(root, "", 0)
        found
    }

    override suspend fun search(query: String): List<Book> = emptyList()
    override suspend fun chapters(book: Book): List<Chapter> =
        scan().firstOrNull { it.first.id == book.id }?.second.orEmpty()
}
