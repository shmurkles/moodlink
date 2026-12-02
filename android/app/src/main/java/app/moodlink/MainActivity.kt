package app.moodlink

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import app.moodlink.notify.MoodNotifier
import app.moodlink.push.PushService
import app.moodlink.ui.DayTheme
import app.moodlink.ui.LocalDayColor
import app.moodlink.ui.MoodWaves
import app.moodlink.ui.averageColor
import app.moodlink.ui.spans
import app.moodlink.ui.StatsScreen
import app.moodlink.widget.ObserverWidget
import app.moodlink.widget.WidgetRoles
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
        amendRequest.value = intent?.getStringExtra(EXTRA_AMEND)
        setContent { App(session, api, amendRequest) }
    }

    // The widget's "Add a secondary mood?" opens the app on the mood it just logged.
    private val amendRequest = mutableStateOf<String?>(null)
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_AMEND)?.let { amendRequest.value = it }
    }

    // the launcher icon follows the 24h color; switch it only while the app isn't on screen
    override fun onStop() {
        super.onStop()
        runCatching { IconSwitcher.apply(this) }
    }

    companion object { const val EXTRA_AMEND = "amend" }
}

private enum class Screen { Login, Role, Tracker, Observer, Stats }

@Composable
private fun App(s: Session, api: Api, amend: MutableState<String?>) {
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
        MoodNotifier.start(ctx) // stale-mood reminders for trackers; clears everything otherwise
        WidgetRoles.apply(ctx, if (s.loggedIn) s.role else "") // widget picker offers only your role's widget
    }

    // The whole app takes the day color: the last 24h average for the tracker (yourself, or who you watch).
    var dayColor by remember { mutableStateOf(s.dayColorArgb.takeIf { it != 0L }?.let { Color(it.toULong() shl 32) }) }
    var dayColorTick by remember { mutableStateOf(0) }
    LaunchedEffect(screen, dayColorTick) {
        val who = when { !s.loggedIn -> ""; s.role == "tracker" -> s.userId; else -> s.watchId }
        if (who.isEmpty()) { dayColor = null; return@LaunchedEffect }
        val now = java.time.Instant.now()
        val from = now.minus(java.time.Duration.ofHours(24))
        runCatching { api.entries(who, from, now) }
            .onSuccess {
                dayColor = averageColor(spans(it, from, now, now))
                s.dayColorArgb = dayColor?.let { c -> (c.value shr 32).toLong() } ?: 0L
                android.util.Log.i("Moodlink", "day color: who=$who entries=${it.size} color=$dayColor")
            }
            .onFailure { android.util.Log.w("Moodlink", "day color failed", it) }
    }

    // Logging out means a new email code to get back in, so it always asks first.
    var confirmLogout by remember { mutableStateOf(false) }
    val logout = { confirmLogout = true }

    // Renew the session on every open; if the server says it's gone, go back to login instead of failing quietly.
    LaunchedEffect(Unit) {
        if (s.loggedIn) runCatching { api.refreshAuth() }.onFailure { android.util.Log.w("Moodlink", "session renewal failed", it) }
    }
    LaunchedEffect(Unit) {
        AuthEvents.lost.collect { MoodNotifier.stop(ctx); screen = Screen.Login }
    }
    DayTheme(dayColor) { Surface(Modifier.fillMaxSize()) { when (screen) {
        Screen.Login -> LoginScreen(s, api) { screen = home() }
        Screen.Role -> RoleScreen(api) { screen = home() }
        Screen.Tracker -> TrackerHome(s, api, amend, onStats = { statsFor = s.userId; screen = Screen.Stats },
            onSubmitted = { dayColorTick++ }, onLogout = logout)
        Screen.Observer -> ObserverHome(s, api, onStats = { statsFor = it; screen = Screen.Stats },
            onLoaded = { dayColorTick++ }, onLogout = logout)
        Screen.Stats -> StatsScreen(api, statsFor, onBack = { screen = home() })
    }
    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text("Log out?") },
        text = { Text("You'll need a new code from your email to sign back in.") },
        confirmButton = {
            TextButton(onClick = {
                confirmLogout = false
                MoodNotifier.stop(ctx); s.clear(); screen = Screen.Login
            }) { Text("Log out") }
        },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Cancel") } },
        containerColor = Color.White,
    )
    } }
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
    // the selected tile's edge shading slowly breathes in and out
    val breath by rememberInfiniteTransition(label = "breath")
        .animateFloat(0.35f, 1f, infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Mood.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { m ->
                    val isSel = m == selected
                    Box(
                        Modifier.weight(1f).height(76.dp)
                            .shadow(2.dp, RoundedCornerShape(18.dp))
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (isSel) m.color else lerp(Color.White, m.color, 0.22f))
                            // selected tile: the stroke is darkest at the edge and fades into the fill toward the middle
                            .then(if (isSel) Modifier.drawBehind {
                                val steps = 12
                                val w = 0.7.dp.toPx()
                                for (i in 0 until steps) {
                                    val inset = i * w + w / 2
                                    drawRoundRect(
                                        Color.Black.copy(alpha = 0.34f * breath * (1f - i / steps.toFloat())),
                                        topLeft = Offset(inset, inset),
                                        size = Size(size.width - inset * 2, size.height - inset * 2),
                                        cornerRadius = CornerRadius((18.dp.toPx() - inset).coerceAtLeast(0f)),
                                        style = Stroke(w),
                                    )
                                }
                            } else Modifier)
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
fun TagChips(tags: List<Tag>, selected: Set<String>, accent: Color, trailing: @Composable () -> Unit = {}, onToggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        tags.forEach { t ->
            FilterChip(
                selected = t.key in selected,
                onClick = { onToggle(t.key) },
                label = { Text(t.label) },
                colors = FilterChipDefaults.filterChipColors(containerColor = Color.White, selectedContainerColor = lerp(Color.White, accent, 0.35f)),
            )
        }
        trailing()
    }
}

@Composable
private fun TrackerHome(s: Session, api: Api, amend: MutableState<String?>, onStats: () -> Unit, onSubmitted: () -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val haptic = LocalHapticFeedback.current

    // The draft. Every open starts empty: you pick a mood (and its details) fresh each time.
    var mood by remember { mutableStateOf<Mood?>(null) }
    var tags by remember { mutableStateOf(emptySet<String>()) }
    var note by remember { mutableStateOf("") }
    var showBody by remember { mutableStateOf(false) }
    var showNote by remember { mutableStateOf(false) }
    // true right after Submit, until anything is changed again
    var submitted by remember { mutableStateOf(false) }
    // opened from the widget's "Add a secondary mood?": Submit adds details to the entry the widget just logged
    var amending by remember { mutableStateOf(false) }
    // bumps whenever the draft is cleared, so the details panel resets without a closing animation
    var draftId by remember { mutableStateOf(0) }

    var invite by remember { mutableStateOf("") }
    var inviteError by remember { mutableStateOf("") }
    // shown briefly where the code card was, once someone has used the code
    var inviteNotice by remember { mutableStateOf("") }
    // While a code is on screen, check every few seconds whether someone used it, and close the card when they do.
    LaunchedEffect(invite) {
        if (invite.isEmpty()) return@LaunchedEffect
        val before = runCatching { api.myObserverIds() }.getOrNull() ?: return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(3000)
            val now = runCatching { api.myObserverIds() }.getOrNull() ?: continue
            if ((now - before).isNotEmpty()) {
                invite = ""
                inviteNotice = "Observer connected"
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                kotlinx.coroutines.delay(4000)
                inviteNotice = ""
                break
            }
        }
    }
    // New invite codes: one every 2 minutes (the server enforces it too). Counts down on the button.
    var inviteReadyAt by remember { mutableStateOf(0L) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(inviteReadyAt) {
        while (System.currentTimeMillis() < inviteReadyAt) { nowMs = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
        nowMs = System.currentTimeMillis()
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val burst = remember { Animatable(0f) }
    // 0..1 over the opening fade: rows appear one after another from the top
    val intro = remember { Animatable(0f) }

    fun clearDraft() {
        mood = null; tags = emptySet(); note = ""; showBody = false; showNote = false
        submitted = false; amending = false; error = ""; draftId++
    }
    fun edited() { submitted = false }

    // Leaving the app clears the draft while it's hidden, so nothing visibly closes when you come back.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> if (!saving) {
                    clearDraft()
                    scope.launch { intro.snapTo(0f) }
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> scope.launch {
                    launch { intro.animateTo(1f, tween(1400, easing = LinearEasing)) }
                    // the app is open now, so the widget can go back to its grid
                    if (s.widgetPrompt.isNotEmpty()) { s.widgetPrompt = ""; app.moodlink.widget.refreshTrackerWidget(ctx) }
                    runCatching { api.refreshMyMood() }   // picks up moods set from the widget or another device
                }
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    // From the widget prompt: start on the mood it just logged, with the details open.
    LaunchedEffect(amend.value) {
        val key = amend.value ?: return@LaunchedEffect
        amend.value = null
        val m = Mood.of(key) ?: return@LaunchedEffect
        if (s.myMood == m.key) { clearDraft(); mood = m; amending = true }
    }

    val dirty = mood != null && !submitted

    fun submit() = scope.launch {
        val m = mood ?: return@launch
        saving = true; error = ""
        try {
            if (!amending) api.logMood(m)   // every submit is a new entry
            if (tags.isNotEmpty() || note.isNotBlank() || amending) api.updateDetails(tags.toList(), note)
            amending = false
            submitted = true
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            app.moodlink.widget.refreshTrackerWidget(ctx)
            MoodNotifier.refresh(ctx)
            onSubmitted()
            burst.snapTo(0f)
            burst.animateTo(1f, tween(1800, easing = LinearEasing))
            burst.snapTo(0f)
        } catch (e: Exception) {
            error = "Not saved: ${e.message ?: "network error"}"
        } finally { saving = false }
    }

    // staggered fade-in: row i starts 120ms after row i-1, each takes 500ms, and rises a few dp
    val rise = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }
    fun Modifier.reveal(i: Int) = graphicsLayer {
        val a = ((intro.value * 1400f - i * 120f) / 500f).coerceIn(0f, 1f)
        alpha = a; translationY = (1f - a) * rise
    }

    Box(Modifier.fillMaxSize()) {
        // Until a mood is picked the background is the last 24h average; picking one blends to it over a second.
        MoodWaves(mood?.color ?: LocalDayColor.current, burst.value, Modifier.matchParentSize().reveal(0))

        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(36.dp))
            Text("How are you?", Modifier.reveal(1), fontSize = 28.sp, fontWeight = FontWeight.Bold)

            Box(Modifier.reveal(2)) {
                MoodGrid(mood) { m ->
                    if (m != mood) { mood = m; tags = emptySet(); amending = false; edited() }
                }
            }

            // Opens with a slide when a mood is tapped.
            key(draftId) {
                var lastMood by remember { mutableStateOf(mood) }
                if (mood != null) lastMood = mood
                val curve = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                AnimatedVisibility(
                    visible = mood != null,
                    enter = expandVertically(tween(520, easing = curve), expandFrom = Alignment.Top) + fadeIn(tween(380, delayMillis = 80)),
                    exit = shrinkVertically(tween(360, easing = curve), shrinkTowards = Alignment.Top) + fadeOut(tween(200)),
                ) { lastMood?.let { m ->
                    // body controls take the mood's color too (darkened so the text stays readable)
                    val ink = if (m.color.luminance() > 0.35f) lerp(m.color, Color.Black, 0.45f) else m.color
                    Column(
                        Modifier.fillMaxWidth().shadow(2.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(lerp(Color.White, m.color, 0.10f)).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("More specific? (optional)", fontWeight = FontWeight.Medium)
                        TagChips(m.tags, tags, m.color) { k -> tags = if (k in tags) tags - k else tags + k; edited() }
                        TextButton(onClick = { showBody = !showBody }, contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = ink)) {
                            Text(if (showBody) "Body ▴" else "Body ▾", fontWeight = FontWeight.Medium)
                        }
                        if (showBody) TagChips(BODY_TAGS, tags, m.color, trailing = {
                            // custom note lives in the body row, right after the last symptom
                            FilterChip(
                                selected = showNote || note.isNotBlank(),
                                onClick = { showNote = !showNote },
                                colors = FilterChipDefaults.filterChipColors(containerColor = Color.White, selectedContainerColor = lerp(Color.White, m.color, 0.35f)),
                                label = { Text(if (note.isNotBlank() && !showNote) "\"${note.take(16)}${if (note.length > 16) "..." else ""}\"" else "+ custom") },
                            )
                        }) { k -> tags = if (k in tags) tags - k else tags + k; edited() }
                        if (showBody && showNote) {
                            OutlinedTextField(note, { note = it.take(280); edited() }, placeholder = { Text("Write your own...") }, modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                                    focusedBorderColor = ink, cursorColor = ink))
                        }
                    }
                } }
            }

            // Submit: colored + enabled when there's something to send; afterwards it stays as a quiet "Submitted".
            val c = mood?.color ?: Color(0xFFBDBDBD)
            // While submitting, lighter bands of the mood color rise through it like the screen background;
            // once it says "Submitted" it settles to a solid fill, so the change itself is the feedback.
            val live = mood != null && saving
            val bands by rememberInfiniteTransition(label = "submitted")
                .animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "rise")
            val pill = RoundedCornerShape(50)
            Button(
                onClick = { submit() },
                enabled = dirty && !saving,
                elevation = ButtonDefaults.buttonElevation(2.dp, 2.dp, 2.dp, 2.dp, 0.dp),
                modifier = Modifier.reveal(3).fillMaxWidth().height(54.dp)
                    .then(if (live) Modifier.clip(pill).drawBehind {
                        drawRect(c)
                        val period = size.height * 1.6f
                        val start = size.height - bands * period
                        val light = lerp(c, Color.White, 0.38f)
                        drawRect(Brush.verticalGradient(
                            0f to light.copy(alpha = 0f), 0.5f to light.copy(alpha = 0.85f), 1f to light.copy(alpha = 0f),
                            startY = start, endY = start + period, tileMode = TileMode.Repeated,
                        ))
                    } else Modifier),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c, contentColor = mood?.onColor() ?: Color.White,
                    // once submitted it keeps the mood's color; only the label changes
                    disabledContainerColor = when { live -> Color.Transparent; mood != null -> c; else -> lerp(Color.White, c, 0.18f) },
                    disabledContentColor = mood?.onColor() ?: Color(0xFF616161),
                ),
            ) {
                Text(
                    when {
                        saving -> "Submitting..."
                        mood == null -> "Pick a mood"
                        submitted -> "Submitted"
                        else -> "Submit"
                    },
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)

            // these follow the app theme, i.e. the 24h day color
            HorizontalDivider(Modifier.reveal(4))
            Button(onClick = onStats, elevation = ButtonDefaults.buttonElevation(2.dp), modifier = Modifier.reveal(4).fillMaxWidth()) { Text("My stats") }
            val waitS = ((inviteReadyAt - nowMs + 999) / 1000).coerceAtLeast(0)
            Button(modifier = Modifier.reveal(5).fillMaxWidth(),
                elevation = ButtonDefaults.buttonElevation(2.dp, 2.dp, 2.dp, 2.dp, 2.dp),
                enabled = waitS == 0L,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White, contentColor = MaterialTheme.colorScheme.primary,
                    disabledContainerColor = Color.White, disabledContentColor = Color(0xFF9E9E9E)),
                onClick = {
                    scope.launch {
                        inviteError = ""
                        runCatching { api.createInvite() }
                            .onSuccess { invite = it; inviteReadyAt = System.currentTimeMillis() + 120_000 }
                            .onFailure { e ->
                                inviteError = e.message ?: "Couldn't make a code"
                                // server says wait: pick up its countdown
                                Regex("in ([0-9]+)s").find(inviteError)?.let { inviteReadyAt = System.currentTimeMillis() + it.groupValues[1].toLong() * 1000 }
                            }
                    }
                }) {
                Text(if (waitS > 0) "New code in %d:%02d".format(waitS / 60, waitS % 60) else if (invite.isEmpty()) "Invite an observer" else "New invite code")
            }
            if (inviteError.isNotEmpty() && waitS == 0L) Text(inviteError, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            if (invite.isNotEmpty()) {
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                var copied by remember(invite) { mutableStateOf(false) }
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(2.dp),
                ) {
                    Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Share this code (valid 24h)", Modifier.weight(1f), fontSize = 14.sp, color = Color.Gray)
                            // the code stays valid after closing; it just stops taking up the screen
                            TextButton(onClick = { invite = "" }) { Text("Close") }
                        }
                        Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(invite, Modifier.weight(1f), fontSize = 34.sp, letterSpacing = 6.sp, fontWeight = FontWeight.Medium)
                            OutlinedButton(onClick = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(invite)); copied = true
                            }) { Text(if (copied) "Copied" else "Copy") }
                        }
                    }
                }
            }
            if (inviteNotice.isNotEmpty()) Text(inviteNotice, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = onLogout, modifier = Modifier.reveal(6)) { Text("Log out") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObserverHome(s: Session, api: Api, onStats: (String) -> Unit, onLoaded: () -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var nudgeStatus by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // Start from the cached card so the screen isn't empty while the server answers.
    var list by remember { mutableStateOf(listOfNotNull(api.cachedWatched())) }
    var loaded by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    suspend fun reload() {
        try {
            list = api.watching()
            loaded = true
            api.cacheWatched(list)
            ObserverWidget().updateAll(ctx)
            onLoaded() // the person being watched is known now, so the theme can take their day color
        } catch (e: Exception) { error = e.message ?: "Failed" }
    }
    LaunchedEffect(Unit) { reload() }

    // Same look as the tracker's screen: rising bands in her current mood's color (her 24h color if she
    // hasn't logged anything), a bold title, flat rounded panels, and a top-down fade-in on open.
    val intro = remember { Animatable(0f) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> scope.launch { intro.snapTo(0f) }
                androidx.lifecycle.Lifecycle.Event.ON_START -> scope.launch { intro.animateTo(1f, tween(1400, easing = LinearEasing)) }
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val rise = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }
    fun Modifier.reveal(i: Int) = graphicsLayer {
        val a = ((intro.value * 1400f - i * 120f) / 500f).coerceIn(0f, 1f)
        alpha = a; translationY = (1f - a) * rise
    }
    val current = list.firstOrNull()?.latest?.mood

    Box(Modifier.fillMaxSize()) {
    MoodWaves(current?.color ?: LocalDayColor.current, 0f, Modifier.matchParentSize().reveal(0))
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(36.dp))
        Text("Checking in", Modifier.reveal(1), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        list.forEach { w ->
            val m = w.latest?.mood
            // white card; the strip is her current mood. Accents around it use her 24h day color (the theme).
            Row(
                Modifier.reveal(2).fillMaxWidth().height(IntrinsicSize.Min).shadow(2.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                    .background(Color.White).clickable { onStats(w.id) },
            ) {
                Box(Modifier.width(14.dp).fillMaxHeight().background(m?.color ?: Color(0xFFE0E0E0)))
                Column(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(w.name, fontSize = 14.sp, color = Color.Gray)
                    Text(m?.label ?: "No check-ins yet", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    // how she feels, then body symptoms on their own pill in her mood's tint
                    val feel = moodTagsText(w.latest?.tags.orEmpty())
                    if (feel.isNotEmpty()) Text(feel)
                    val body = bodyTagsText(w.latest?.tags.orEmpty())
                    if (body.isNotEmpty()) Text("body: $body", Modifier.padding(top = 2.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (m != null) lerp(Color.White, m.color, 0.18f) else Color(0xFFEEEEEE)).padding(horizontal = 8.dp, vertical = 2.dp),
                        fontSize = 13.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = Color(0xFF555555))
                    val note = w.latest?.note.orEmpty()
                    if (note.isNotBlank()) Text("\"$note\"", fontSize = 13.sp)
                    if (m != null) Text("since ${relativeTime(w.latest?.at.orEmpty())}", fontSize = 12.sp, color = Color.Gray)
                }
            }
            // Reminder: sends her phone a push asking her to update her mood (one per minute at most).
            Column(
                Modifier.reveal(3).fillMaxWidth().shadow(2.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                    .background(lerp(Color.White, m?.color ?: Color(0xFFBDBDBD), 0.10f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Reminder", fontWeight = FontWeight.Medium)
                Text("Send ${w.name} a notification asking for a mood update.", fontSize = 14.sp, color = Color(0xFF616161))
                Button(
                    onClick = {
                        scope.launch {
                            val result = try { api.nudge(w.id, "update"); "Reminder sent" }
                            catch (e: Exception) { e.message ?: "Couldn't send" }
                            nudgeStatus = nudgeStatus + (w.id to result)
                        }
                    },
                    elevation = ButtonDefaults.buttonElevation(2.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) { Text("Send a reminder", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                nudgeStatus[w.id]?.let { Text(it, fontSize = 12.sp, color = Color.Gray) }
            }
            HorizontalDivider(Modifier.reveal(4))
            Button(onClick = { onStats(w.id) }, elevation = ButtonDefaults.buttonElevation(2.dp), modifier = Modifier.reveal(4).fillMaxWidth()) { Text("Stats") }
        }

        // An observer follows one person: the code box only shows until they've connected.
        if (loaded && list.isEmpty()) {
            Text("Enter the invite code from the person you're checking in on", Modifier.reveal(2))
            Row(Modifier.reveal(2), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(code, { code = it.uppercase().take(6) }, singleLine = true, modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White))
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    scope.launch {
                        try { val w = api.redeem(code); s.watchId = w.id; code = ""; reload() }
                        catch (e: Exception) { error = e.message ?: "Failed" }
                    }
                }) { Text("Connect") }
            }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onLogout, modifier = Modifier.reveal(5)) { Text("Log out") }
    }
    }
}
