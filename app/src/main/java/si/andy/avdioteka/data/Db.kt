package si.andy.avdioteka.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    /** Identifikator na Internet Archivu, prek njega dobimo ocene. */
    @ColumnInfo(defaultValue = "") val archiveId: String = "",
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

/** Ocene poslušalcev z Internet Archiva. */
@Entity(tableName = "ratings")
data class Rating(@PrimaryKey val archiveId: String, val stars: Double, val votes: Int, val downloads: Long)

data class BookWithState(
    val stars: Double?,
    val votes: Int?,
    val downloads: Long?,
    @Embedded val book: Book,
    val chapterIdx: Int?,
    val positionMs: Long?,
    val lastPlayed: Long?,
    val finished: Boolean?,
    val favorite: Boolean?,
)

private const val JOINED =
    "SELECT b.*, s.chapterIdx, s.positionMs, s.lastPlayed, s.finished, s.favorite, r.stars, r.votes, r.downloads " +
        "FROM books b LEFT JOIN state s ON s.bookId = b.id LEFT JOIN ratings r ON r.archiveId = b.archiveId"
private const val FILTERS =
    " (:genre = '' OR b.genres LIKE '%|' || :genre || '|%') AND (:language = '' OR b.language = :language) AND (:source = '' OR b.source = :source)"

private const val SCORE = "(COALESCE(r.stars, 0) * COALESCE(r.votes, 0) + 17.5) / (COALESCE(r.votes, 0) + 5)"
private const val SORT =
    "(CASE :sort WHEN 'best' THEN $SCORE WHEN 'popular' THEN COALESCE(r.downloads, 0) ELSE 0 END) DESC"

@Dao
interface BookDao {
    @Upsert suspend fun upsert(books: List<Book>)
    @Query("SELECT * FROM books WHERE id = :id") suspend fun get(id: String): Book?
    @Query("SELECT * FROM books WHERE id = :id") fun watch(id: String): Flow<Book?>
    @Query("SELECT COUNT(*) FROM books") fun count(): Flow<Int>
    @Query("SELECT DISTINCT language FROM books WHERE language != '' ORDER BY language") fun languages(): Flow<List<String>>
    @Query("DELETE FROM books WHERE source = :source") suspend fun deleteSource(source: String)

    @Query("SELECT COUNT(*) FROM books b JOIN ratings r ON r.archiveId = b.archiveId") fun ratedCount(): Flow<Int>
    @Upsert suspend fun upsertRatings(ratings: List<Rating>)
    @Query("SELECT COUNT(*) FROM ratings") suspend fun ratingCount(): Int
    @Query("SELECT * FROM ratings WHERE archiveId = :id") fun watchRating(id: String): Flow<Rating?>

    @Query("$JOINED WHERE $FILTERS ORDER BY $SORT, COALESCE(r.downloads, 0) DESC, b.popularity DESC, b.title LIMIT 300")
    fun browse(genre: String, language: String, source: String, sort: String): Flow<List<BookWithState>>

    @Query(
        "$JOINED JOIN books_fts ON books_fts.rowid = b.rowid WHERE books_fts MATCH :match AND $FILTERS " +
            "ORDER BY $SORT, (b.title LIKE :prefix || '%') DESC, (b.title LIKE '%' || :prefix || '%') DESC, " +
            "(b.author LIKE '%' || :prefix || '%') DESC, COALESCE(r.downloads, 0) DESC, b.title LIMIT 300"
    )
    fun search(match: String, prefix: String, genre: String, language: String, source: String, sort: String): Flow<List<BookWithState>>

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

@Database(entities = [Book::class, BookFts::class, Chapter::class, BookState::class, Rating::class], version = 2, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun dao(): BookDao

    companion object {
        private val ADD_RATINGS = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN archiveId TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS ratings (archiveId TEXT NOT NULL, stars REAL NOT NULL, " +
                        "votes INTEGER NOT NULL, downloads INTEGER NOT NULL, PRIMARY KEY(archiveId))")
            }
        }

        fun create(context: Context) = Room.databaseBuilder(context, Db::class.java, "avdioteka.db")
            .addMigrations(ADD_RATINGS).build()
    }
}
