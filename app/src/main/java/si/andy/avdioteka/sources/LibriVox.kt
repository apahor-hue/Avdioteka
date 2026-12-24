package si.andy.avdioteka.sources

import kotlinx.serialization.json.*
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.Chapter

class LibriVox : Source {
    override val key = "librivox"
    override val label = "LibriVox"
    private val api = "https://librivox.org/api/feed/audiobooks?format=json&extended=1&coverart=1"
    private val listFields = "&fields=" + enc("{id,title,description,language,totaltimesecs,authors,genres,url_iarchive,coverart_thumbnail}")

    /** Ena stran kataloga; prazen seznam pomeni konec. */
    suspend fun page(offset: Int, limit: Int, since: Long = 0): List<Book> {
        val extra = if (since > 0) "&since=$since" else ""
        return parse(fetchText("$api$listFields&limit=$limit&offset=$offset$extra"))
    }

    override suspend fun search(query: String): List<Book> {
        val byTitle = parse(fetchText("$api$listFields&limit=40&title=${enc("^$query")}"))
        val byAuthor = parse(fetchText("$api$listFields&limit=40&author=${enc(query.substringAfterLast(' '))}"))
        return (byTitle + byAuthor).distinctBy { it.id }
    }

    override suspend fun chapters(book: Book): List<Chapter> {
        val text = fetchText("$api&id=${book.ref}") ?: return emptyList()
        val b = (json.parseToJsonElement(text) as JsonObject).objects("books").firstOrNull() ?: return emptyList()
        return b.objects("sections").filter { it.str("listen_url").isNotBlank() }.mapIndexed { i, s ->
            Chapter(book.id, i, stripHtml(s.str("title")).ifBlank { "Poglavje ${i + 1}" },
                s.str("listen_url"), parseDuration(s.str("playtime")))
        }
    }

    fun parse(text: String?): List<Book> {
        if (text == null) return emptyList()
        val root = json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        return root.objects("books").mapNotNull { b ->
            val id = b.str("id")
            if (id.isBlank()) return@mapNotNull null
            val archive = b.str("url_iarchive").trimEnd('/').substringAfterLast('/')
            Book(
                id = "$key:$id", source = key, ref = id,
                title = stripHtml(b.str("title")),
                author = b.objects("authors").joinToString(", ") { "${it.str("first_name")} ${it.str("last_name")}".trim() },
                description = stripHtml(b.str("description")),
                language = b.str("language"),
                coverUrl = b.str("coverart_thumbnail").ifBlank {
                    if (archive.isBlank()) "" else "https://archive.org/services/img/$archive"
                }.ifBlank { null },
                durationSec = b.str("totaltimesecs").toLongOrNull() ?: 0,
                genres = Genres.tag(b.objects("genres").joinToString(" ; ") { it.str("name") }),
                popularity = 1000,
                archiveId = archive,
            )
        }
    }
}
