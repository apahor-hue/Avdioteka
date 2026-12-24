package si.andy.avdioteka.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "books", indices = [Index("source"), Index("language")])
data class Book(
    @PrimaryKey val id: String,
    val source: String,
    val ref: String,
    val title: String,
    val author: String,
    val description: String = "",
    val language: String = "",
    val coverUrl: String? = null,
    val durationSec: Long = 0,
    /** Oblika "|Kriminalke|Humor|". */
    val genres: String = "",
    val popularity: Long = 0,
) {
    val genreList get() = genres.split('|').filter { it.isNotBlank() }
}

@Fts4(contentEntity = Book::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "books_fts")
data class BookFts(val title: String, val author: String, val description: String)

@Entity(tableName = "chapters", primaryKeys = ["bookId", "idx"])
data class Chapter(
    val bookId: String,
    val idx: Int,
    val title: String,
    val url: String,
    val durationSec: Long = 0,
    val localPath: String? = null,
)

/** Uporabnikovo stanje; sinhronizacija kataloga ga nikoli ne prepiše. */
@Entity(tableName = "state")
data class BookState(
    @PrimaryKey val bookId: String,
    val chapterIdx: Int = 0,
    val positionMs: Long = 0,
    val lastPlayed: Long = 0,
    val finished: Boolean = false,
    val favorite: Boolean = false,
)

data class BookWithState(
    @Embedded val book: Book,
    val chapterIdx: Int?,
    val positionMs: Long?,
    val lastPlayed: Long?,
    val finished: Boolean?,
    val favorite: Boolean?,
)

private const val JOINED =
    "SELECT b.*, s.chapterIdx, s.positionMs, s.lastPlayed, s.finished, s.favorite FROM books b LEFT JOIN state s ON s.bookId = b.id"
private const val FILTERS =
    " (:genre = '' OR b.genres LIKE '%|' || :genre || '|%') AND (:language = '' OR b.language = :language) AND (:source = '' OR b.source = :source)"

@Dao
interface BookDao {
    @Upsert suspend fun upsert(books: List<Book>)
    @Query("SELECT * FROM books WHERE id = :id") suspend fun get(id: String): Book?
    @Query("SELECT * FROM books WHERE id = :id") fun watch(id: String): Flow<Book?>
    @Query("SELECT COUNT(*) FROM books") fun count(): Flow<Int>
    @Query("SELECT DISTINCT language FROM books WHERE language != '' ORDER BY language") fun languages(): Flow<List<String>>
    @Query("DELETE FROM books WHERE source = :source") suspend fun deleteSource(source: String)

    @Query("$JOINED WHERE $FILTERS ORDER BY b.popularity DESC, b.title LIMIT 300")
    fun browse(genre: String, language: String, source: String): Flow<List<BookWithState>>

    @Query(
        "$JOINED JOIN books_fts ON books_fts.rowid = b.rowid WHERE books_fts MATCH :match AND $FILTERS " +
            "ORDER BY (b.title LIKE :prefix || '%') DESC, (b.title LIKE '%' || :prefix || '%') DESC, " +
            "(b.author LIKE '%' || :prefix || '%') DESC, b.popularity DESC, b.title LIMIT 300"
    )
    fun search(match: String, prefix: String, genre: String, language: String, source: String): Flow<List<BookWithState>>

    @Query("$JOINED WHERE s.lastPlayed > 0 ORDER BY s.lastPlayed DESC")
    fun history(): Flow<List<BookWithState>>

    @Query("$JOINED WHERE s.favorite = 1 ORDER BY b.title")
    fun favorites(): Flow<List<BookWithState>>

    @Query("$JOINED WHERE b.id IN (SELECT bookId FROM chapters WHERE localPath IS NOT NULL) AND b.source != 'local' ORDER BY b.title")
    fun downloaded(): Flow<List<BookWithState>>

    @Query("SELECT * FROM chapters WHERE bookId = :id ORDER BY idx") suspend fun chapters(id: String): List<Chapter>
    @Query("SELECT * FROM chapters WHERE bookId = :id ORDER BY idx") fun watchChapters(id: String): Flow<List<Chapter>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChapters(chapters: List<Chapter>)
    @Query("DELETE FROM chapters WHERE bookId = :id") suspend fun deleteChapters(id: String)
    @Query("UPDATE chapters SET localPath = :path WHERE bookId = :id AND idx = :idx")
    suspend fun setLocalPath(id: String, idx: Int, path: String?)

    @Query("SELECT * FROM state WHERE bookId = :id") suspend fun state(id: String): BookState?
    @Query("SELECT * FROM state WHERE bookId = :id") fun watchState(id: String): Flow<BookState?>
    @Upsert suspend fun saveState(state: BookState)
}

@Database(entities = [Book::class, BookFts::class, Chapter::class, BookState::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun dao(): BookDao

    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, Db::class.java, "avdioteka.db").build()
    }
}
