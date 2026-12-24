package si.andy.avdioteka.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import si.andy.avdioteka.data.BookWithState

fun length(sec: Long): String = if (sec <= 0) "" else if (sec >= 3600) "${sec / 3600} h ${sec % 3600 / 60} min" else "${sec / 60} min"

fun ratingLine(stars: Double?, votes: Int?, downloads: Long?): String = listOf(
    when {
        downloads == null || downloads <= 0 -> ""
        downloads >= 1000 -> "${downloads / 1000} tis. poslušanj"
        else -> "$downloads poslušanj"
    },
    if ((votes ?: 0) > 0) "★ %.1f (%d)".format(stars, votes) else "brez ocen",
).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
fun Cover(url: String?, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Headphones, null)
        AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun BookRow(item: BookWithState, onClick: () -> Unit) {
    val book = item.book
    val status = when {
        item.finished == true -> "✓ Poslušano"
        (item.lastPlayed ?: 0) > 0 -> "Poglavje ${(item.chapterIdx ?: 0) + 1}"
        else -> ""
    }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Cover(book.coverUrl, 56.dp) },
        headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(listOf(book.author, length(book.durationSec), status).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 2)
                Text(ratingLine(item.stars, item.votes, item.downloads), color = MaterialTheme.colorScheme.primary)
            }
        },
    )
}

@Composable
private fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(options) { (value, label) ->
            FilterChip(selected = selected == value, onClick = { onSelect(if (selected == value) "" else value) },
                label = { Text(label) })
        }
    }
}

@Composable
fun SearchScreen(vm: AppViewModel, open: (String) -> Unit) {
    val filter by vm.filter.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    val languages by vm.languages.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val sync by vm.syncText.collectAsStateWithLifecycle()
    val rated by vm.rated.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = filter.query,
            onValueChange = { vm.filter.value = filter.copy(query = it) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            placeholder = { Text("Naslov, avtor, opis…") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (filter.query.isNotEmpty()) IconButton(onClick = { vm.filter.value = filter.copy(query = "") }) {
                    Icon(Icons.Filled.Close, "Počisti")
                }
            },
            singleLine = true,
        )
        // Vrstico je mogoče podrsati, da se na ozkem zaslonu gumbi ne stisnejo.
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Razvrsti:", style = MaterialTheme.typography.labelLarge)
            listOf("popular" to "Poslušanja", "best" to "Ocena", "" to "Ujemanje").forEach { (value, label) ->
                FilterChip(selected = filter.sort == value, onClick = { vm.filter.value = filter.copy(sort = value) },
                    label = { Text(label) })
            }
        }
        Chips(si.andy.avdioteka.sources.Genres.all.map { it to it }, filter.genre) { vm.filter.value = filter.copy(genre = it) }
        Chips(languages.map { it to it }.sortedBy { if (it.first == "Slovene") "0" else if (it.first == "English") "1" else it.first },
            filter.language) { vm.filter.value = filter.copy(language = it) }
        Chips(vm.sources, filter.source) { vm.filter.value = filter.copy(source = it) }
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(listOf("$count knjig", "$rated s številom poslušanj", sync).filter { it.isNotBlank() }.joinToString(" · "),
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        if (results.isEmpty()) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (count == 0) "Katalog je še prazen. Vpiši iskanje ali ga naloži zdaj." else "Ni zadetkov.")
            if (count == 0) Button(onClick = vm::sync) { Text("Naloži katalog zdaj") }
        }
        LazyColumn { items(results, key = { it.book.id }) { item -> BookRow(item) { open(item.book.id) } } }
    }
}

@Composable
fun HistoryScreen(vm: AppViewModel, open: (String) -> Unit) {
    val history by vm.history.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableIntStateOf(0) }
    val list = when (section) {
        0 -> history.filter { it.finished != true }
        1 -> history.filter { it.finished == true }
        else -> favorites
    }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = section) {
            listOf("V teku", "Končane", "Priljubljene").forEachIndexed { i, label ->
                Tab(selected = section == i, onClick = { section = i }, text = { Text(label) })
            }
        }
        if (list.isEmpty()) Text("Tu še ni nič.", Modifier.padding(16.dp))
        LazyColumn { items(list, key = { it.book.id }) { item -> BookRow(item) { open(item.book.id) } } }
    }
}

@Composable
fun DownloadsScreen(vm: AppViewModel, open: (String) -> Unit) {
    val list by vm.downloaded.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("Prenesene knjige", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
        if (list.isEmpty()) Text("Prenos zaženeš na strani knjige.", Modifier.padding(horizontal = 16.dp))
        LazyColumn { items(list, key = { it.book.id }) { item -> BookRow(item) { open(item.book.id) } } }
    }
}

@Composable
fun SourcesScreen(vm: AppViewModel) {
    val sync by vm.syncText.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val feeds by vm.feeds.collectAsStateWithLifecycle()
    var url by rememberSaveable { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::folder) }
    val web = LocalUriHandler.current
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Avdioteka $version") }
        item { Text("Katalog", style = MaterialTheme.typography.titleMedium) }
        item { Text("$count knjig. ${sync}") }
        item { Button(onClick = vm::sync) { Text("Osveži zdaj (tudi mobilni podatki)") } }
        item { HorizontalDivider() }
        item { Text("Moje datoteke", style = MaterialTheme.typography.titleMedium) }
        item { Text("Vsaka mapa z MP3 ali M4B datotekami je ena knjiga.") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { pick.launch(null) }) { Text("Izberi mapo") }
                if (vm.hasFolder) OutlinedButton(onClick = { vm.scan() }) { Text("Osveži") }
            }
        }
        item { HorizontalDivider() }
        item { Text("RSS / podcasti", style = MaterialTheme.typography.titleMedium) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(url, { url = it }, Modifier.weight(1f), placeholder = { Text("https://…") }, singleLine = true)
                IconButton(onClick = { if (url.isNotBlank()) { vm.addRss(url); url = "" } }) { Icon(Icons.Filled.Add, "Dodaj") }
            }
        }
        items(feeds) { feed ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(feed, Modifier.weight(1f), maxLines = 2)
                IconButton(onClick = { vm.removeRss(feed) }) { Icon(Icons.Filled.Delete, "Odstrani") }
            }
        }
        item { HorizontalDivider() }
        item { Text("Slovenske zvočne knjige", style = MaterialTheme.typography.titleMedium) }
        item { TextButton(onClick = { web.openUri("https://audioknjige.si/") }) { Text("audioknjige.si") } }
        item { TextButton(onClick = { web.openUri("https://app.audibook.si/") }) { Text("Audibook (izposoja prek knjižnice)") } }
    }
}
