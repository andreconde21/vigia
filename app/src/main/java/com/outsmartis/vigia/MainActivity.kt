package com.outsmartis.vigia

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF0E0F12)
private val Surface = Color(0xFF16181D)
private val Fg = Color(0xFFE6E6E6)
private val Dim = Color(0xFF8A8F98)
private val Red = Color(0xFFE5534B)
private val Amber = Color(0xFFE0A030)
private val Green = Color(0xFF57AB5A)
private val Blue = Color(0xFF6CB6FF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Surface, primary = Blue)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { App() }
            }
        }
    }
}

@Composable
private fun App() {
    val store = Store.get(LocalContext.current)
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val l: () -> Unit = { main.post { tick++ } }
        store.addListener(l)
        onDispose { store.removeListener(l) }
    }
    var editing by remember { mutableStateOf(!store.configured) }
    // Refresh while the screen is visible: at once, then every minute; nothing in the background.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(store.configured, editing) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (store.configured && !editing) {
                store.refreshIfStale(60_000L)
                delay(60_000L)
            }
        }
    }
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        if (editing) SetupScreen(store, canCancel = store.configured) { editing = false; store.refresh() }
        else MonitorsScreen(store, tick) { editing = true }
    }
}

@Composable
private fun SetupScreen(store: Store, canCancel: Boolean, done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(store.baseUrl) }
    var key by remember { mutableStateOf(store.apiKey) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Vigia", color = Fg, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("Your Uptime Kuma at a glance. Vigia reads Kuma's /metrics, with an API key if your Kuma asks for one; it talks only to your server.", color = Dim)
        OutlinedTextField(url, { url = it }, label = { Text("Kuma address") }, singleLine = true,
            placeholder = { Text("https://kuma.example.com") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(key, { key = it }, label = { Text("API key (if Kuma asks for one)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        TextButton(enabled = UrlCheck.problem(url, BuildConfig.DEBUG) == null, onClick = {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url.trim().trimEnd('/') + "/settings/api-keys")))
        }) { Text("Create a key in Kuma (Settings → API Keys)") }
        result?.let { Text(it, color = if (it == "OK") Green else Red) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy && url.isNotBlank(), onClick = {
                busy = true; result = null
                scope.launch {
                    val err = withContext(Dispatchers.IO) { store.test(url, key) }
                    busy = false
                    if (err == null) {
                        if (url.trim().trimEnd('/') != store.baseUrl) store.forgetData()
                        store.baseUrl = url; store.apiKey = key
                        done()
                    } else result = err
                }
            }) { Text(if (busy) "Checking…" else "Check and save") }
            if (canCancel) OutlinedButton(onClick = done) { Text("Cancel") }
        }
        Spacer(Modifier.weight(1f))
        Text("Tip: in Yoke, turn on Settings → Status dots → Vigia to see a dot with the number of monitors down on your home screen.",
            color = Dim, fontSize = 13.sp)
    }
}

@Composable
private fun MonitorsScreen(store: Store, tick: Int, edit: () -> Unit) {
    val ctx = LocalContext.current
    val snap = remember(tick) { store.snapshot() }
    var showAll by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val level = Summary.level(snap, now)

    val shown = Summary.order(snap.monitors).filter { m ->
        (showAll || m.status == Status.Down || m.status == Status.Pending) &&
            query.lowercase().split(' ').filter { it.isNotBlank() }.all { w ->
                w in (m.name + " " + m.tags.joinToString(" ") + " " + m.url).lowercase()
            }
    }
    val groups = shown.groupBy { Summary.group(it) }.toList()
        .sortedWith(compareBy<Pair<String?, List<Monitor>>> { it.first == null }.thenBy { it.first })

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(levelColor(level), 14)
            Spacer(Modifier.width(10.dp))
            Text("Vigia", color = Fg, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(enabled = !store.refreshing, onClick = { store.refresh() }) { Text(if (store.refreshing) "…" else "Refresh") }
            TextButton(onClick = edit) { Text("Server") }
        }
        Text(
            buildList {
                if (snap.fetchedAt > 0) { add(Summary.line(snap)); add("updated " + Summary.ago(snap.fetchedAt, now).let { if (it == "now") "now" else "$it ago" }) }
                else add("Checking…")
            }.joinToString(" · "),
            color = Dim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp),
        )
        if (snap.error != null && snap.errorAt >= snap.fetchedAt) {
            Text("Last check failed: ${snap.error}", color = Red, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!showAll, { showAll = false }, label = { Text("Problems ${snap.problems}") })
            FilterChip(showAll, { showAll = true }, label = { Text("All ${snap.monitors.size}") })
        }
        if (showAll) {
            OutlinedTextField(query, { query = it }, placeholder = { Text("Search") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        snap.fetchedAt == 0L -> if (snap.error != null) "No data yet" else "Checking…"
                        !showAll -> "All ${snap.monitors.size} monitors are up"
                        else -> "Nothing matches"
                    },
                    color = if (!showAll && snap.fetchedAt > 0) Green else Dim, fontSize = 18.sp,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                groups.forEach { (name, rows) ->
                    item(key = "g:$name") {
                        Text(name ?: "Other", color = Dim, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp))
                    }
                    items(rows, key = { it.id }) { m ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Store.monitorUrl(store.baseUrl, m.id)))
                            }.padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Dot(statusColor(m.status), 10)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(m.name, color = Fg, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val since = snap.downSince[m.id]?.let { " · for " + Summary.ago(it, now).let { a -> if (a == "now") "<1m" else a } }.orEmpty()
                                Text(Summary.detail(m) + since, color = Dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Dot(color: Color, size: Int) = Box(Modifier.size(size.dp).clip(CircleShape).background(color))

private fun statusColor(s: Status) = when (s) {
    Status.Down -> Red; Status.Pending -> Amber; Status.Up -> Green; Status.Maintenance -> Blue; Status.Unknown -> Dim
}

private fun levelColor(l: Level) = when (l) {
    Level.Alert -> Red; Level.Warn -> Amber; Level.Ok -> Green; Level.Stale -> Dim
}
