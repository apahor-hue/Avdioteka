package si.andy.avdioteka.sources

import kotlinx.serialization.json.*
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.Chapter
import si.andy.avdioteka.data.Rating
import java.net.URLEncoder

/** Internet Archive: samo posnetki z oznako javne lasti ali Creative Commons. */
data class Review(val stars: Int, val title: String, val body: String, val reviewer: String)

class Archive : Source {
    override val key = "archive"
    override val label = "Internet Archive"

    private val base = "mediatype:audio AND collection:audio_bookspoetry AND NOT collection:librivoxaudio " +
        "AND licenseurl:(*publicdomain* OR *creativecommons*)"

    suspend fun page(page: Int, rows: Int, extra: String = ""): List<Book> {
        val q = if (extra.isBlank()) base else "$base AND ($extra)"
        val fields = listOf("identifier", "title", "creator", "description", "language", "subject", "downloads")
            .joinToString("") { "&fl%5B%5D=$it" }
        val url = "https://archive.org/advancedsearch.php?q=${enc(q)}$fields" +
            "&rows=$rows&page=$page&sort%5B%5D=${enc("downloads desc")}&output=json"
        return parse(fetchText(url))
    }

    /** Ocene za LibriVox in ostale posnetke, po 5000 naenkrat. Vrne naslednji kazalec ali null. */
    suspend fun ratings(cursor: String?): Pair<List<Rating>, String?> {
        val q = "collection:librivoxaudio OR ($base)"
        val url = "https://archive.org/services/search/v1/scrape?q=${enc(q)}" +
            "&fields=identifier,avg_rating,num_reviews,downloads&count=5000" +
            (cursor?.let { "&cursor=${enc(it)}" } ?: "")
        return parseRatings(fetchText(url))
    }

    fun parseRatings(text: String?): Pair<List<Rating>, String?> {
        val root = text?.let { json.parseToJsonElement(it) as? JsonObject } ?: return emptyList<Rating>() to null
        val list = root.objects("items").map {
            Rating(it.str("identifier"), it.str("avg_rating").toDoubleOrNull() ?: 0.0,
                it.str("num_reviews").toIntOrNull() ?: 0, it.str("downloads").toLongOrNull() ?: 0)
        }
        return list to root.str("cursor").ifBlank { null }
    }

    /** Mnenja poslušalcev; povedo predvsem, kako dober je bralec. */
    suspend fun reviews(archiveId: String): List<Review> {
        val text = fetchText("https://archive.org/metadata/$archiveId") ?: return emptyList()
        return (json.parseToJsonElement(text) as JsonObject).objects("reviews").map {
            Review(it.str("stars").toIntOrNull() ?: 0, stripHtml(it.str("reviewtitle")),
                stripHtml(it.str("reviewbody")).take(600), it.str("reviewer"))
        }.reversed().take(8)
    }

    override suspend fun search(query: String): List<Book> {
        val words = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }
        if (words.isEmpty()) return emptyList()
        val all = words.joinToString(" AND ")
        return page(1, 50, "title:($all) OR creator:($all)")
    }

    fun parse(text: String?): List<Book> {
        if (text == null) return emptyList()
        val response = (json.parseToJsonElement(text) as? JsonObject)?.get("response") as? JsonObject ?: return emptyList()
        return response.objects("docs").mapNotNull { d ->
            val id = d.str("identifier")
            if (id.isBlank()) return@mapNotNull null
            Book(
                id = "$key:$id", source = key, ref = id,
                title = d.str("title").ifBlank { id },
                author = d.str("creator"),
                description = stripHtml(d.str("description")).take(3000),
                language = language(d.str("language").substringBefore(',')),
                coverUrl = "https://archive.org/services/img/$id",
                genres = Genres.tag(d.str("subject")),
                archiveId = id,
                popularity = (d.str("downloads").toLongOrNull() ?: 0).coerceAtMost(999),
            )
        }
    }

    private fun language(code: String) = when (code.trim().lowercase()) {
        "eng", "en", "english" -> "English"
        "ger", "deu", "de", "german" -> "German"
        "fre", "fra", "fr", "french" -> "French"
        "ita", "it", "italian" -> "Italian"
        "spa", "es", "spanish" -> "Spanish"
        "slv", "sl", "slovenian", "slovene" -> "Slovene"
        "hrv", "hr", "croatian" -> "Croatian"
        else -> code.trim()
    }

    override suspend fun chapters(book: Book): List<Chapter> {
        val text = fetchText("https://archive.org/metadata/${book.ref}") ?: return emptyList()
        return parseFiles(book, text)
    }

    fun parseFiles(book: Book, text: String): List<Chapter> {
        val files = (json.parseToJsonElement(text) as JsonObject).objects("files")
            .filter { it.str("name").endsWith(".mp3", true) }
        // Isti posnetek je pogosto v več bitnih hitrostih: izberemo eno skupino.
        val groups = files.groupBy { it.str("format") }
        val chosen = listOf("VBR MP3", "128Kbps MP3", "64Kbps MP3").firstNotNullOfOrNull { groups[it] }
            ?: groups.values.maxByOrNull { it.size } ?: return emptyList()
        return chosen.sortedWith { a, b -> NaturalOrder.compare(a.str("name"), b.str("name")) }.mapIndexed { i, f ->
            val name = f.str("name")
            val path = name.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            Chapter(book.id, i, f.str("title").ifBlank { name.substringAfterLast('/').removeSuffix(".mp3") },
                "https://archive.org/download/${book.ref}/$path", parseDuration(f.str("length")))
        }
    }
}
