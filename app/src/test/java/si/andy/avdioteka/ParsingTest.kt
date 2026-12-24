package si.andy.avdioteka

import org.junit.Assert.assertEquals
import org.junit.Test
import si.andy.avdioteka.sources.*

class ParsingTest {
    @Test fun naturalOrder() =
        assertEquals(listOf("2.mp3", "10.mp3"), listOf("10.mp3", "2.mp3").sortedWith(NaturalOrder))

    @Test fun duration() {
        assertEquals(3723L, parseDuration("1:02:03"))
        assertEquals(123L, parseDuration("123.4"))
    }

    @Test fun genres() {
        assertEquals("|Znanstvena fantastika|", Genres.tag("Science Fiction"))
        assertEquals("", Genres.tag("Non-fiction"))
    }

    @Test fun librivox() {
        val books = LibriVox().parse(
            """{"books":[{"id":"47","title":"Test","totaltimesecs":60,"authors":[{"first_name":"A","last_name":"B"}]}]}""")
        assertEquals("librivox:47", books.single().id)
        assertEquals("A B", books.single().author)
    }
}
