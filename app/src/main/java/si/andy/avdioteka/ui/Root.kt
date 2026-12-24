package si.andy.avdioteka.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun Root(vm: AppViewModel = viewModel()) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors) {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var bookId by rememberSaveable { mutableStateOf<String?>(null) }
        var fullPlayer by rememberSaveable { mutableStateOf(false) }
        val playback by vm.player.state.collectAsStateWithLifecycle()
        val message by vm.message.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(message) {
            message?.let { snackbar.showSnackbar(it); vm.message.value = null }
        }
        LaunchedEffect(playback.error) { playback.error?.let { vm.message.value = it } }
        BackHandler(enabled = fullPlayer || bookId != null) {
            if (fullPlayer) fullPlayer = false else bookId = null
        }
        val tabs = listOf(
            "Išči" to Icons.Filled.Search, "Poslušane" to Icons.Filled.History,
            "Prenesene" to Icons.Filled.DownloadDone, "Viri" to Icons.Filled.Tune,
        )
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    if (playback.bookId.isNotEmpty() && !fullPlayer) {
                        Surface(tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth().clickable { fullPlayer = true }) {
                            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(playback.cover, 44.dp)
                                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                    Text(playback.bookTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(playback.chapterTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = vm.player::back) { Icon(Icons.Filled.FastRewind, "Nazaj 15 sekund") }
                                IconButton(onClick = vm.player::toggle) {
                                    Icon(if (playback.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Predvajaj ali ustavi")
                                }
                            }
                        }
                    }
                    NavigationBar {
                        tabs.forEachIndexed { i, (label, icon) ->
                            NavigationBarItem(
                                selected = tab == i,
                                onClick = { tab = i; bookId = null; fullPlayer = false },
                                icon = { Icon(icon, null) }, label = { Text(label) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                val open: (String) -> Unit = { bookId = it }
                val id = bookId
                when {
                    fullPlayer -> PlayerScreen(vm, playback) { fullPlayer = false }
                    id != null -> BookScreen(vm, id) { bookId = null }
                    tab == 0 -> SearchScreen(vm, open)
                    tab == 1 -> HistoryScreen(vm, open)
                    tab == 2 -> DownloadsScreen(vm, open)
                    else -> SourcesScreen(vm)
                }
            }
        }
    }
}
