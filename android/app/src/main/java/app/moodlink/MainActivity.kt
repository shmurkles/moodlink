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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import app.moodlink.notify.MoodNotifier
import app.moodlink.push.PushService
import app.moodlink.ui.StatsScreen
import app.moodlink.widget.ObserverWidget
import app.moodlink.widget.TrackerWidget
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

@Composable
fun MoodGrid(selected: Mood?, onPick: (Mood) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Mood.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { m ->
                    val isSel = m == selected
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(m.color.copy(alpha = if (isSel) 0.45f else 0.15f))
                            .then(if (isSel) Modifier.border(2.dp, m.color, RoundedCornerShape(14.dp)) else Modifier)
                            .clickable { onPick(m) }.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(m.emoji, fontSize = 30.sp)
                        Text(m.label, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackerHome(s: Session, api: Api, onStats: () -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var current by remember { mutableStateOf(Mood.of(s.myMood)) }
    var note by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }

    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("How are you feeling?", fontSize = 24.sp)
        current?.let { Text("Now: ${it.emoji} ${it.label} · ${relativeTime(s.myMoodAt)}") }
        OutlinedTextField(note, { note = it.take(280) }, label = { Text("Optional note") }, modifier = Modifier.fillMaxWidth())
        MoodGrid(current) { m ->
            scope.launch {
                try {
                    api.logMood(m, note)
                    current = m; note = ""; msg = "Logged ${m.label}"
                    TrackerWidget().updateAll(ctx)
                    MoodNotifier.refresh(ctx)
                } catch (e: Exception) { msg = e.message ?: "Failed" }
            }
        }
        if (msg.isNotEmpty()) Text(msg)

        HorizontalDivider()
        Button(onClick = onStats, modifier = Modifier.fillMaxWidth()) { Text("My monthly stats") }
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

@Composable
private fun ObserverHome(s: Session, api: Api, onStats: (String) -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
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
        Text("Checking in", fontSize = 24.sp)
        list.forEach { w ->
            val m = w.latest?.mood
            val at = w.latest?.at.orEmpty()
            val note = w.latest?.note.orEmpty()
            ElevatedCard(Modifier.fillMaxWidth().clickable { onStats(w.id) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m?.emoji ?: "·", fontSize = 40.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(w.name, fontSize = 18.sp)
                        Text(if (m != null) "${m.label} · ${relativeTime(at)}" else "No check-ins yet")
                        if (note.isNotBlank()) Text("“$note”", fontSize = 13.sp)
                    }
                    Text("Stats ›")
                }
            }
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
