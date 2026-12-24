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

    @Test fun archive() = runBlocking {
        val source = Archive()
        val books = source.page(1, 50)
        println("Internet Archive: ${books.size}")
        assertTrue(books.isNotEmpty())
        assertTrue(books.take(10).any { source.chapters(it).isNotEmpty() })
    }
}
