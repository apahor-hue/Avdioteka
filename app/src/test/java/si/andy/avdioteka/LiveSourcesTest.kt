package si.andy.avdioteka

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import si.andy.avdioteka.sources.*

/** Preveri prave API-je; v CI teče ločeno. */
class LiveSourcesTest {
    private fun check(source: Source, query: String) = runBlocking {
        val books = source.search(query)
        println("${source.label}: ${books.size} zadetkov, naslovnic ${books.count { it.coverUrl != null }}, " +
            "z žanri ${books.count { it.genres.isNotBlank() }}")
        assertTrue(books.isNotEmpty())
        val chapters = source.chapters(books.first())
        println("${books.first().title}: ${chapters.size} poglavij, ${chapters.firstOrNull()?.url}")
        assertTrue(chapters.isNotEmpty())
    }

    @Test fun librivox() = check(LibriVox(), "Pride and Prejudice")

    @Test fun librivoxCatalogPage() = runBlocking {
        val page = LibriVox().page(0, 100)
        println("Stran kataloga: ${page.size}, z žanri ${page.count { it.genres.isNotBlank() }}")
        assertTrue(page.size > 50)
        assertTrue(page.count { it.genres.isNotBlank() } > 30)
    }

    @Test fun ratings() = runBlocking {
        val source = Archive()
        val (list, cursor) = source.ratings(null)
        println("Stran ocen: ${list.size}, ocenjenih ${list.count { it.votes > 0 }}, več strani ${cursor != null}")
        assertTrue(list.size > 1000 && list.any { it.votes > 0 })
        val book = LibriVox().search("Pride and Prejudice").first { it.archiveId.isNotBlank() }
        val reviews = source.reviews(book.archiveId)
        println("Stran mnenj: ${reviews.size} za ${book.archiveId}")
        println("Stran Open Library: ${bookRating(book.title, book.author)}")
    }

    @Test fun archive() = runBlocking {
        val source = Archive()
        val books = source.page(1, 50)
        println("Internet Archive: ${books.size}")
        assertTrue(books.isNotEmpty())
        assertTrue(books.take(10).any { source.chapters(it).isNotEmpty() })
    }
}
