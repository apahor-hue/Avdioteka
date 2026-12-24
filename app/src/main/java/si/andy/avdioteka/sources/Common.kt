package si.andy.avdioteka.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.Chapter
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Nov vir = nov razred s tem vmesnikom, dodan v App. */
interface Source {
    val key: String
    val label: String
    suspend fun search(query: String): List<Book>
    suspend fun chapters(book: Book): List<Chapter>
}

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Avdioteka/1.0 (personal)").build()) }
    .build()

/** Vrne null pri 404 (LibriVox tako sporoči, da ni zadetkov). */
suspend fun fetchText(url: String): String? = withContext(Dispatchers.IO) {
    http.newCall(Request.Builder().url(url).build()).execute().use {
        when {
            it.code == 404 -> null
            !it.isSuccessful -> throw IOException("HTTP ${it.code}")
            else -> it.body!!.string()
        }
    }
}

val json = Json { ignoreUnknownKeys = true; isLenient = true }

fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

/** API-ji vračajo zdaj niz, zdaj število, zdaj seznam. */
fun JsonObject.str(name: String): String = when (val v = this[name]) {
    is JsonPrimitive -> v.contentOrNull.orEmpty()
    is JsonArray -> v.filterIsInstance<JsonPrimitive>().joinToString(", ") { it.content }
    else -> ""
}

fun JsonObject.objects(name: String): List<JsonObject> =
    (this[name] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

fun stripHtml(s: String): String = s
    .replace(Regex("(?i)<br\\s*/?>|</p>"), "\n")
    .replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
    .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
    .trim()

/** "1:02:03", "02:03" ali "123.4" v sekunde. */
fun parseDuration(s: String): Long =
    s.trim().split(':').fold(0.0) { acc, p -> acc * 60 + (p.toDoubleOrNull() ?: 0.0) }.toLong()

/** "2.mp3" pride pred "10.mp3". */
object NaturalOrder : Comparator<String> {
    private val parts = Regex("\\d+|\\D+")
    override fun compare(a: String, b: String): Int {
        val x = parts.findAll(a.lowercase()).map { it.value }.toList()
        val y = parts.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val c = if (x[i][0].isDigit() && y[i][0].isDigit())
                x[i].toBigInteger().compareTo(y[i].toBigInteger())
            else x[i].compareTo(y[i])
            if (c != 0) return c
        }
        return x.size - y.size
    }
}

/** Ocena knjige same (ne posnetka) med bralci Open Library: povprečje in število glasov. */
suspend fun bookRating(title: String, author: String): Pair<Double, Int>? {
    val url = "https://openlibrary.org/search.json?title=${enc(title.substringBefore('(').trim())}" +
        "&author=${enc(author.substringBefore(','))}&fields=ratings_average,ratings_count&limit=1"
    val text = fetchText(url) ?: return null
    val doc = (json.parseToJsonElement(text) as JsonObject).objects("docs").firstOrNull() ?: return null
    val stars = doc.str("ratings_average").toDoubleOrNull() ?: return null
    val votes = doc.str("ratings_count").toIntOrNull() ?: return null
    return if (votes > 0) stars to votes else null
}

object Genres {
    private val map = linkedMapOf(
        "Kriminalke" to listOf("crime", "mystery", "detective"),
        "Srhljivke in grozljivke" to listOf("horror", "gothic", "thriller", "suspense", "ghost"),
        "Znanstvena fantastika" to listOf("science fiction", "sci-fi"),
        "Fantazija in pravljice" to listOf("fantasy", "fairy", "myth", "legend", "folk"),
        "Pustolovščine" to listOf("adventure", "western", "nautical"),
        "Ljubezenski" to listOf("romance"),
        "Zgodovina" to listOf("history", "historical", "war"),
        "Biografije" to listOf("biography", "memoir", "autobiograph"),
        "Otroške in mladinske" to listOf("children", "juvenile", "young adult", "kids"),
        "Humor" to listOf("humor", "humour", "comedy", "satire"),
        "Poezija" to listOf("poetry", "poem", "verse"),
        "Drama" to listOf("drama", "plays", "theatre", "tragedy"),
        "Filozofija" to listOf("philosophy"),
        "Religija" to listOf("religio", "christian", "bible", "spiritual"),
        "Znanost in narava" to listOf("science", "nature", "animals", "mathematics"),
        "Potopisi" to listOf("travel", "exploration"),
        "Kratke zgodbe" to listOf("short stor", "short works"),
        "Romani" to listOf("fiction", "novel", "literature"),
    )
    val all = map.keys.toList()

    fun tag(raw: String): String {
        val text = raw.lowercase()
            .replace("science fiction", "sci-fi")
            .replace("non-fiction", "").replace("nonfiction", "")
        val hits = map.filter { (_, words) -> words.any { Regex("\\b" + Regex.escape(it)).containsMatchIn(text) } }.keys
        return if (hits.isEmpty()) "" else hits.joinToString("|", "|", "|")
    }
}
