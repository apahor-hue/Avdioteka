package si.andy.avdioteka.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import si.andy.avdioteka.player.Playback
import si.andy.avdioteka.sources.Review

fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun BookScreen(vm: AppViewModel, id: String, close: () -> Unit) {
    val book by remember(id) { vm.dao.watch(id) }.collectAsStateWithLifecycle(null)
    val chapters by remember(id) { vm.dao.watchChapters(id) }.collectAsStateWithLifecycle(emptyList())
    val state by remember(id) { vm.dao.watchState(id) }.collectAsStateWithLifecycle(null)
    val work by remember(id) { vm.downloadWork(id) }.collectAsStateWithLifecycle(emptyList())
    val b = book ?: return
    LaunchedEffect(b.id) { vm.loadChapters(b) }
    var expanded by remember { mutableStateOf(false) }
    val rating by remember(b.archiveId) { vm.rating(b.archiveId) }.collectAsStateWithLifecycle(null)
    val reviews by produceState(emptyList<Review>(), b.id) { value = vm.reviews(b) }
    val readers by produceState<Pair<Double, Int>?>(null, b.id) { value = vm.readersRating(b) }
    val busy = work.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
    val saved = chapters.count { it.localPath != null }
    val started = (state?.lastPlayed ?: 0) > 0 && state?.finished != true

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cover(b.coverUrl, 120.dp)
                    Column {
                        Text(b.title, style = MaterialTheme.typography.titleLarge)
                        Text(b.author)
                        Text(listOf(length(b.durationSec), b.language, b.genreList.joinToString()).filter { it.isNotBlank() }
                            .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Posnetek: " + ratingLine(rating?.stars, rating?.votes, rating?.downloads),
                    color = MaterialTheme.colorScheme.primary)
                readers?.let { (stars, votes) -> Text("Knjiga med bralci: ★ %.1f (%d)".format(stars, votes)) }
                Button(onClick = { vm.play(b) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (started) "Nadaljuj (poglavje ${state!!.chapterIdx + 1}, ${clock(state!!.positionMs)})" else "Predvajaj")
                }
                Row {
                    val favorite = state?.favorite == true
                    IconButton(onClick = { vm.favorite(b.id, !favorite) }) {
                        Icon(if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Priljubljena")
                    }
                    val finished = state?.finished == true
                    IconButton(onClick = { vm.finished(b.id, !finished) }) {
                        Icon(if (finished) Icons.Filled.CheckCircle else Icons.Filled.CheckCircleOutline, "Poslušano")
                    }
                    if (b.source != "local") {
                        if (!busy && (chapters.isEmpty() || saved < chapters.size))
                            IconButton(onClick = { vm.download(b.id) }) { Icon(Icons.Filled.Download, "Prenesi") }
                        if (saved > 0 || busy)
                            IconButton(onClick = { vm.removeDownload(b.id) }) { Icon(Icons.Filled.Delete, "Izbriši prenos") }
                    }
                }
                if (busy) Text("Prenašam: $saved / ${chapters.size}")
                if (b.description.isNotBlank()) Text(b.description, maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { expanded = !expanded })
                if (reviews.isNotEmpty()) {
                    var all by remember { mutableStateOf(false) }
                    Text("Mnenja poslušalcev", style = MaterialTheme.typography.titleMedium)
                    reviews.take(if (all) reviews.size else 2).forEach { r ->
                        Column {
                            Text("★".repeat(r.stars.coerceIn(0, 5)) + " " + r.title, style = MaterialTheme.typography.titleSmall)
                            Text(r.body, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!all && reviews.size > 2) TextButton(onClick = { all = true }) { Text("Vsa mnenja (${reviews.size})") }
                }
                if (chapters.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        itemsIndexed(chapters) { i, ch ->
            ListItem(
                modifier = Modifier.clickable { vm.play(b, i) },
                headlineContent = { Text(ch.title) },
                supportingContent = { Text(if (ch.durationSec > 0) clock(ch.durationSec * 1000) else "") },
                leadingContent = { Text("${i + 1}") },
                trailingContent = {
                    if (state?.lastPlayed != 0L && state?.chapterIdx == i) Icon(Icons.Filled.Bookmark, "Tu si ostal")
                    else if (ch.localPath != null) Icon(Icons.Filled.DownloadDone, "Preneseno")
                },
            )
        }
    }
}

@Composable
fun PlayerScreen(vm: AppViewModel, p: Playback, close: () -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            IconButton(onClick = close) { Icon(Icons.Filled.KeyboardArrowDown, "Zapri") }
        }
        Cover(p.cover, 240.dp)
        Text(p.bookTitle, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2)
        Text(p.chapterTitle, textAlign = TextAlign.Center, maxLines = 2)
        if (p.buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
        Slider(
            value = drag ?: p.positionMs.toFloat().coerceIn(0f, p.durationMs.toFloat().coerceAtLeast(1f)),
            onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { vm.player.seek(it.toLong()) }; drag = null },
            valueRange = 0f..p.durationMs.toFloat().coerceAtLeast(1f),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(drag?.toLong() ?: p.positionMs))
            Text(clock(p.durationMs))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = vm.player::previous) { Icon(Icons.Filled.SkipPrevious, "Prejšnje poglavje") }
            TextButton(onClick = vm.player::back) { Text("−15 s") }
            FilledIconButton(onClick = vm.player::toggle, modifier = Modifier.size(72.dp)) {
                Icon(if (p.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Predvajaj ali ustavi", Modifier.size(40.dp))
            }
            TextButton(onClick = vm.player::forward) { Text("+30 s") }
            IconButton(onClick = vm.player::next) { Icon(Icons.Filled.SkipNext, "Naslednje poglavje") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box {
                OutlinedButton(onClick = { speedMenu = true }) { Text("Hitrost ${p.speed}×") }
                DropdownMenu(speedMenu, { speedMenu = false }) {
                    listOf(0.8f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f).forEach {
                        DropdownMenuItem(text = { Text("$it×") }, onClick = { vm.player.speed(it); speedMenu = false })
                    }
                }
            }
            Box {
                OutlinedButton(onClick = { sleepMenu = true }) {
                    Text(if (p.sleepLeftSec > 0) "Spanje ${clock(p.sleepLeftSec * 1000L)}" else "Časovnik za spanje")
                }
                DropdownMenu(sleepMenu, { sleepMenu = false }) {
                    listOf(0, 10, 15, 30, 45, 60).forEach {
                        DropdownMenuItem(text = { Text(if (it == 0) "Izklop" else "$it min") },
                            onClick = { vm.player.sleep(it); sleepMenu = false })
                    }
                }
            }
        }
    }
}
