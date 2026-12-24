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
        ActivityScenario.launch(MainActivity::class.java).use {
            val book = app.librivox.search("Pride and Prejudice").first()
            app.dao.upsert(listOf(book))
            assertTrue(app.dao.search("pride*", "Pride", "", "", "").first().isNotEmpty())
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
            withContext(Dispatchers.Main) { player.toggle() }
            scope.cancel()
            device.wakeUp()
        }
    }
}
