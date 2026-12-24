package si.andy.avdioteka.sources

import android.content.Context
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.Chapter
import java.io.IOException
import java.io.StringReader

/** Podcasti in viri RSS, ki jih dodaš sam (npr. radijske igre in branja). */
class Rss(context: Context) : Source {
    override val key = "rss"
    override val label = "RSS"
    private val prefs = context.getSharedPreferences("rss", Context.MODE_PRIVATE)

    fun feeds(): List<String> = prefs.getStringSet("feeds", emptySet()).orEmpty().sorted()
    fun remove(url: String) = prefs.edit().putStringSet("feeds", feeds().toSet() - url).apply()

    suspend fun add(url: String): Book {
        val (book, _) = load(url.trim())
        prefs.edit().putStringSet("feeds", feeds().toSet() + url.trim()).apply()
        return book
    }

    override suspend fun search(query: String): List<Book> = emptyList()
    override suspend fun chapters(book: Book): List<Chapter> = load(book.ref).second

    private suspend fun load(url: String): Pair<Book, List<Chapter>> {
        val text = fetchText(url) ?: throw IOException("Vir ne obstaja")
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(StringReader(text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')))
        var title = ""; var author = ""; var description = ""; var image: String? = null
        var inItem = false; var itemTitle = ""; var audio = ""; var duration = 0L
        val items = mutableListOf<Triple<String, String, Long>>()
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) when (p.name) {
                "item" -> { inItem = true; itemTitle = ""; audio = ""; duration = 0 }
                "title" -> p.nextText().trim().let { if (inItem) itemTitle = it else if (title.isEmpty()) title = it }
                "enclosure" -> audio = p.getAttributeValue(null, "url").orEmpty()
                "itunes:duration" -> p.nextText().let { if (inItem) duration = parseDuration(it) }
                "itunes:author" -> p.nextText().let { if (!inItem) author = it.trim() }
                "itunes:image" -> if (!inItem) image = p.getAttributeValue(null, "href")
                "description" -> p.nextText().let { if (!inItem) description = stripHtml(it) }
            } else if (event == XmlPullParser.END_TAG && p.name == "item") {
                inItem = false
                if (audio.isNotBlank()) items += Triple(itemTitle, audio, duration)
            }
            event = p.next()
        }
        if (items.isEmpty()) throw IOException("V viru ni zvočnih datotek")
        // Podcasti navadno navajajo najnovejše najprej.
        val ordered = items.reversed()
        val id = "$key:$url"
        val book = Book(id, key, url, title.ifBlank { url }, author, description, coverUrl = image,
            durationSec = ordered.sumOf { it.third })
        return book to ordered.mapIndexed { i, (t, u, d) -> Chapter(id, i, t, u, d) }
    }
}
