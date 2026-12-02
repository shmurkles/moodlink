package app.moodlink

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import app.moodlink.notify.MoodNotifier
import app.moodlink.push.PushService
import app.moodlink.ui.StatsScreen
import app.moodlink.widget.ObserverWidget
import app.moodlink.widget.TrackerWidget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) MoodNotifier.start(this)
            }.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val session = Session(this)
        val api = Api(session)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App(session, api) } } }
    }
}

private enum class Screen { Login, Role, Tracker, Observer, Stats }

@Composable
private fun App(s: Session, api: Api) {
    fun home() = when {
        !s.loggedIn -> Screen.Login
        s.role == "tracker" -> Screen.Tracker
        s.role == "observer" -> Screen.Observer
        else -> Screen.Role
    }
    var screen by remember { mutableStateOf(home()) }
    var statsFor by remember { mutableStateOf("") }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(screen) {
        if (s.loggedIn && s.role.isNotEmpty()) {
            PushService.registerIfAvailable(ctx)
            if (s.role == "tracker") {
                runCatching { api.syncTimezone() }
                runCatching { api.refreshMyMood() }
            }
        }
        MoodNotifier.start(ctx) // shows the status notification for trackers, clears it otherwise
    }

    val logout = { MoodNotifier.stop(ctx); s.clear(); screen = Screen.Login }
    when (screen) {
        Screen.Login -> LoginScreen(s, api) { screen = home() }
        Screen.Role -> RoleScreen(api) { screen = home() }
        Screen.Tracker -> TrackerHome(s, api, onStats = { statsFor = s.userId; screen = Screen.Stats }, onLogout = logout)
        Screen.Observer -> ObserverHome(s, api, onStats = { statsFor = it; screen = Screen.Stats }, onLogout = logout)
        Screen.Stats -> StatsScreen(api, statsFor, onBack = { screen = home() })
    }
}

// ---------------------------------------------------------------------------

@Composable
private fun LoginScreen(s: Session, api: Api, onDone: () -> Unit) {
    var server by remember { mutableStateOf(s.baseUrl) }
    var email by remember { mutableStateOf(s.email) }
    var code by remember { mutableStateOf("") }
    var otpId by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(24.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Moodlink", fontSize = 32.sp)
        OutlinedTextField(server, { server = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())

        if (otpId != null) {
            OutlinedTextField(code, { code = it }, label = { Text("6-digit code from your email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        }

        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true; error = ""
            scope.launch {
                try {
                    s.baseUrl = server
                    if (otpId == null) {
                        otpId = api.startLogin(email.trim())
                    } else {
                        api.finishLogin(otpId!!, code)
                        onDone()
                    }
                } catch (e: Exception) {
                    error = e.message ?: "Something went wrong"
                } finally { busy = false }
            }
        }) { Text(if (otpId == null) "Email me a code" else "Sign in") }

        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun RoleScreen(api: Api, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    fun pick(role: String) = scope.launch {
        try { api.setRole(role); onDone() } catch (e: Exception) { error = e.message ?: "Failed" }
    }
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("How will you use Moodlink?", fontSize = 22.sp)
        ElevatedCard(Modifier.fillMaxWidth().clickable { pick("tracker") }) {
            Column(Modifier.padding(16.dp)) {
                Text("I'll track my mood", fontSize = 18.sp)
                Text("Log how you feel from a home-screen widget. People you invite can see it.")
            }
        }
        ElevatedCard(Modifier.fillMaxWidth().clickable { pick("observer") }) {
            Column(Modifier.padding(16.dp)) {
                Text("I'm checking in on someone", fontSize = 18.sp)
                Text("See their current mood and monthly patterns. You'll need their invite code.")
            }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

// ---------------------------------------------------------------------------

/** 2 x 3 grid of big color tiles. One tap = mood set. */
@Composable
fun MoodGrid(selected: Mood?, selectedSince: String = "", onPick: (Mood) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Mood.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { m ->
                    val isSel = m == selected
                    Box(
                        Modifier.weight(1f).height(76.dp).clip(RoundedCornerShape(18.dp))
                            .background(if (isSel) m.color else m.color.copy(alpha = 0.22f))
                            .then(if (isSel) Modifier.border(3.dp, Color.Black.copy(alpha = 0.25f), RoundedCornerShape(18.dp)) else Modifier)
                            .clickable { onPick(m) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(m.label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                                color = if (isSel) m.onColor() else Color(0xFF1F1F1F))
                            // how long the current mood has been set, shown only on the selected tile
                            if (isSel && selectedSince.isNotEmpty()) {
                                Text(selectedSince, fontSize = 12.sp, color = m.onColor().copy(alpha = 0.75f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagChips(tags: List<Tag>, selected: Set<String>, accent: Color, onToggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        tags.forEach { t ->
            FilterChip(
                selected = t.key in selected,
                onClick = { onToggle(t.key) },
                label = { Text(t.label) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.35f)),
            )
        }
    }
}

/** Save feedback under the mood grid: "Saving…" -> "✓ Bright saved" (fades) or an error that stays. */
private data class SaveStatus(val text: String, val ok: Boolean, val done: Boolean)

@Composable
private fun TrackerHome(s: Session, api: Api, onStats: () -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val haptic = LocalHapticFeedback.current
    fun savedTags() = s.myTags.split(',').filter { it.isNotBlank() }.toSet()

    var current by remember { mutableStateOf(Mood.of(s.myMood)) }
    var tags by remember { mutableStateOf(savedTags()) }
    var note by remember { mutableStateOf(s.myNote) }
    var showBody by remember { mutableStateOf(tags.any { t -> BODY_TAGS.any { it.key == t } }) }
    var showNote by remember { mutableStateOf(s.myNote.isNotBlank()) }
    var invite by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<SaveStatus?>(null) }

    // Pick up moods set from the widget / another device.
    LaunchedEffect(Unit) {
        runCatching { api.refreshMyMood() }
        current = Mood.of(s.myMood); tags = savedTags(); note = s.myNote
    }
    // Success messages fade after a few seconds; errors stay until the next try.
    LaunchedEffect(status) {
        if (status?.ok == true && status?.done == true) { delay(3000); status = null }
    }

    suspend fun refreshSurfaces() {
        TrackerWidget().updateAll(ctx)
        MoodNotifier.refresh(ctx)
    }
    fun saveDetails() = scope.launch {
        status = SaveStatus("Saving…", ok = true, done = false)
        try {
            api.updateDetails(tags.toList(), note)
            status = SaveStatus("✓ Details saved", ok = true, done = true)
            refreshSurfaces()
        } catch (e: Exception) {
            status = SaveStatus("Not saved: ${e.message ?: "network error"}", ok = false, done = true)
        }
    }

    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("How are you?", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)

        MoodGrid(current, relativeTime(s.myMoodAt)) { m ->
            scope.launch {
                status = SaveStatus("Saving…", ok = true, done = false)
                try {
                    api.logMood(m)
                    current = m; tags = emptySet(); note = ""
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    status = SaveStatus("✓ ${m.label} saved", ok = true, done = true)
                    refreshSurfaces()
                } catch (e: Exception) {
                    status = SaveStatus("Not saved: ${e.message ?: "network error"}", ok = false, done = true)
                }
            }
        }

        status?.let { st ->
            Text(
                st.text,
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (st.ok) Color(0xFFE8F5E9) else Color(0xFFFFEBEE))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                color = if (st.ok) Color(0xFF2E7D32) else Color(0xFFC62828),
                fontWeight = FontWeight.Medium,
            )
        }

        // Optional detail for the current mood. Every chip tap saves immediately.
        current?.let { m ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(m.color.copy(alpha = 0.10f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("More specific? (optional)", fontWeight = FontWeight.Medium)
                TagChips(m.tags, tags, m.color) { k -> tags = if (k in tags) tags - k else tags + k; saveDetails() }
                TextButton(onClick = { showBody = !showBody }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (showBody) "Body ▴" else "Body ▾")
                }
                if (showBody) TagChips(BODY_TAGS, tags, Color(0xFF78909C)) { k -> tags = if (k in tags) tags - k else tags + k; saveDetails() }
                TextButton(onClick = { showNote = !showNote }, contentPadding = PaddingValues(0.dp)) {
                    Text(when {
                        showNote -> "− Custom"
                        note.isNotBlank() -> "+ Custom: “${note.take(24)}${if (note.length > 24) "…" else ""}”"
                        else -> "+ Custom"
                    })
                }
                if (showNote) {
                    OutlinedTextField(note, { note = it.take(280) }, placeholder = { Text("Write your own…") }, modifier = Modifier.fillMaxWidth())
                    if (note != s.myNote) TextButton(onClick = { saveDetails() }) { Text("Save note") }
                }
            }
        }
        HorizontalDivider()
        Button(onClick = onStats, modifier = Modifier.fillMaxWidth()) { Text("My stats") }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
            scope.launch { invite = runCatching { api.createInvite() }.getOrElse { "Error: ${it.message}" } }
        }) { Text("Invite an observer") }
        if (invite.isNotEmpty()) {
            Text("Share this code (valid 24h):")
            Text(invite, fontSize = 34.sp, letterSpacing = 6.sp)
        }
        TextButton(onClick = onLogout) { Text("Log out") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObserverHome(s: Session, api: Api, onStats: (String) -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var nudgeStatus by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var list by remember { mutableStateOf<List<Watched>>(emptyList()) }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    suspend fun reload() {
        try {
            list = api.watching()
            api.refreshWatchCache()
            ObserverWidget().updateAll(ctx)
        } catch (e: Exception) { error = e.message ?: "Failed" }
    }
    LaunchedEffect(Unit) { reload() }

    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Checking in", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        list.forEach { w ->
            val m = w.latest?.mood
            val color = m?.color ?: Color(0xFFE0E0E0)
            ElevatedCard(Modifier.fillMaxWidth().clickable { onStats(w.id) }) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(14.dp).fillMaxHeight().background(color))
                    Column(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(w.name, fontSize = 14.sp, color = Color.Gray)
                        Text(m?.label ?: "No check-ins yet", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                        val tagLine = tagsText(w.latest?.tags.orEmpty())
                        if (tagLine.isNotEmpty()) Text(tagLine)
                        val note = w.latest?.note.orEmpty()
                        if (note.isNotBlank()) Text("“$note”", fontSize = 13.sp)
                        if (m != null) Text("since ${relativeTime(w.latest?.at.orEmpty())}", fontSize = 12.sp, color = Color.Gray)
                    }
                    Text("Stats ›", Modifier.align(Alignment.CenterVertically).padding(end = 16.dp))
                }
            }
            // Nudge: one tap sends the tracker a gentle notification.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MoodNotifier.NUDGES.forEach { (kind, label) ->
                    AssistChip(
                        onClick = {
                            scope.launch {
                                val result = try { api.nudge(w.id, kind); "Sent “$label”" }
                                catch (e: Exception) { e.message ?: "Couldn't send" }
                                nudgeStatus = nudgeStatus + (w.id to result)
                            }
                        },
                        label = { Text(label) },
                    )
                }
            }
            nudgeStatus[w.id]?.let { Text(it, fontSize = 12.sp, color = Color.Gray) }
        }

        HorizontalDivider()
        Text("Add someone with their invite code")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(code, { code = it.uppercase().take(6) }, singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                scope.launch {
                    try { val w = api.redeem(code); s.watchId = w.id; code = ""; reload() }
                    catch (e: Exception) { error = e.message ?: "Failed" }
                }
            }) { Text("Add") }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onLogout) { Text("Log out") }
    }
}
