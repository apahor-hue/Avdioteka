package si.andy.avdioteka

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import si.andy.avdioteka.player.PlayerConnection

@RunWith(AndroidJUnit4::class)
class SmokeTest {
    /** Poišče knjigo, predvaja, ugasne zaslon in preveri, da teče naprej in se mesto shranjuje. */
    @Test fun playsWithScreenOff() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as App
        val device = UiDevice.getInstance(instrumentation)
        // Brez close(): po ugasnjenem zaslonu ta v testni knjižnici odpove.
        ActivityScenario.launch(MainActivity::class.java)
        run {
            val book = app.librivox.search("Pride and Prejudice").first()
            app.dao.upsert(listOf(book))
            assertTrue(app.dao.search("pride*", "Pride", "", "", "", "best").first().isNotEmpty())
            app.repo.loadRatings()
            val top = app.dao.browse("", "", "", "popular").first().first()
            assertTrue("razvrščanje po poslušanjih ne dela", (top.downloads ?: 0) > 0)
            val chapters = app.repo.chapters(book)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val player = withContext(Dispatchers.Main) { PlayerConnection(app, scope) }
            withContext(Dispatchers.Main) { player.play(book, chapters, 0, 0) }
            withTimeout(90_000) { while (!player.state.value.playing) delay(500) }
            device.sleep()
            delay(20_000)
            val position = player.state.value.positionMs
            val saved = app.dao.state(book.id)
            println("position=$position saved=$saved")
            assertTrue("predvajanje se je ustavilo", player.state.value.playing && position > 10_000)
            assertTrue("mesto ni shranjeno", (saved?.positionMs ?: 0) > 5_000)
            // Skok tik pred konec zadnjega poglavja: knjiga se mora označiti kot končana.
            withContext(Dispatchers.Main) { player.play(book, chapters, chapters.lastIndex, 0) }
            withTimeout(90_000) {
                while (player.state.value.chapterIdx != chapters.lastIndex || player.state.value.durationMs <= 0) delay(500)
            }
            withContext(Dispatchers.Main) { player.seek(player.state.value.durationMs - 2000) }
            withTimeout(60_000) { while (app.dao.state(book.id)?.finished != true) delay(500) }
            delay(3_000)
            assertTrue("oznaka končano se je izgubila", app.dao.state(book.id)?.finished == true)
            scope.cancel()
            device.wakeUp()
        }
    }
}
