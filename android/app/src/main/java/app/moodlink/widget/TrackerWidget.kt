package app.moodlink.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.glance.appwidget.updateAll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.cornerRadius
import androidx.glance.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.moodlink.Api
import app.moodlink.MainActivity
import app.moodlink.Mood
import app.moodlink.Session
import app.moodlink.onColor

private val MoodKey = ActionParameters.Key<String>("mood")

/**
 * Glance keeps a widget's composition alive for a while and only recomposes on state changes, so a plain
 * update() can redraw stale prefs. Bumping this makes it re-read the Session.
 */
private val widgetTick = kotlinx.coroutines.flow.MutableStateFlow(0)

/** Redraw the tracker widget with the latest saved state. */
suspend fun refreshTrackerWidget(context: Context) {
    widgetTick.value++
    TrackerWidget().updateAll(context)
}

private val AmendKey = ActionParameters.Key<String>(MainActivity.EXTRA_AMEND)
private val Ink = Color(0xFF1F1F1F)

/** 2x3 grid of moods on the home screen; one tap logs it, then it confirms and offers to add details in the app. */
class TrackerWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val s = Session(context)
        provideContent {
            val tick by widgetTick.collectAsState()
            key(tick) { Content(s) }
        }
    }

    @Composable
    private fun Content(s: Session) {
        val bg = ColorProvider(Color(0xFFFAFAFA))
        if (!s.loggedIn || s.role != "tracker") {
            Box(GlanceModifier.fillMaxSize().background(bg).clickable(actionStartActivity<MainActivity>()),
                contentAlignment = Alignment.Center) {
                Text("Open Moodlink to sign in as a tracker", style = TextStyle(textAlign = TextAlign.Center))
            }
            return
        }
        // feedback state: "saving:<mood>", "ok:<mood>:<ms>", "err:<mood>:<ms>"; old prompts fall back to the grid
        val parts = s.widgetPrompt.split(':')
        val state = parts.getOrNull(0).orEmpty()
        val pMood = Mood.of(parts.getOrNull(1))
        val age = System.currentTimeMillis() - (parts.getOrNull(2)?.toLongOrNull() ?: Long.MAX_VALUE / 2)
        val shown = if (state == "saving") pMood else Mood.of(s.myMood)
        // waves in the current mood's color (or the 24h color before anything is logged), like the app's background
        val waveColor = (pMood ?: shown)?.color?.toArgb()
            ?: s.dayColorArgb.takeIf { it != 0L }?.toInt() ?: 0xFFB0BEC5.toInt()
        // the border around the tiles opens the app
        Box(GlanceModifier.fillMaxSize().background(bg).cornerRadius(16.dp).clickable(actionStartActivity<MainActivity>())) {
            AndroidRemoteViews(WidgetWaves.remoteViews(LocalContext.current, waveColor), GlanceModifier.fillMaxSize())
            Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
                // the card comes up the moment a tile is tapped and fills in when the save is done
                if (pMood != null && (state == "saving" || ((state == "ok" || state == "err") && age < 30 * 60_000L))) Prompt(pMood, state)
                else Grid(shown)
            }
        }
    }

    @Composable
    private fun ColumnScope.Grid(current: Mood?) {
        // 2 columns x 3 rows, even 6dp gaps; same look as the app: light tints, the current one solid with a darker edge
        Mood.entries.chunked(2).forEachIndexed { r, row ->
            if (r > 0) Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                row.forEachIndexed { i, m ->
                    if (i > 0) Spacer(GlanceModifier.width(6.dp))
                    val sel = m == current
                    // tapping the mood that's already set opens the app instead of logging it again
                    val click = if (sel) actionStartActivity<MainActivity>()
                        else actionRunCallback<LogMoodAction>(actionParametersOf(MoodKey to m.key))
                    Box(
                        GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(14.dp)
                            .background(if (sel) lerp(m.color, Color.Black, 0.28f) else lerp(Color.White, m.color, 0.22f))
                            .padding(if (sel) 3.dp else 0.dp)
                            .clickable(click),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            GlanceModifier.fillMaxSize().cornerRadius(11.dp)
                                .background(if (sel) m.color else lerp(Color.White, m.color, 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(m.label, style = TextStyle(
                                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                color = ColorProvider(if (sel) m.onColor() else Ink),
                            ))
                        }
                    }
                }
            }
        }
    }

    /** Shown right after a tap: confirms it (or says it failed), offers to add details in the app, and can be dismissed. */
    @Composable
    private fun ColumnScope.Prompt(m: Mood, phase: String) {
        val ok = phase == "ok"
        val saving = phase == "saving"
        val card = GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(14.dp).background(m.color).padding(12.dp)
        Box(
            when {
                saving -> card
                ok -> card.clickable(actionStartActivity<MainActivity>(actionParametersOf(AmendKey to m.key)))
                else -> card.clickable(actionRunCallback<LogMoodAction>(actionParametersOf(MoodKey to m.key)))
            },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(when { saving -> m.label; ok -> "${m.label} logged"; else -> "Couldn't save ${m.label}" },
                    style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ColorProvider(m.onColor()), textAlign = TextAlign.Center))
                Spacer(GlanceModifier.height(10.dp))
                // same size slot either way, so nothing jumps when the save finishes and the button replaces the bar
                Box(GlanceModifier.height(36.dp), contentAlignment = Alignment.Center) {
                    if (saving) {
                        // the launcher animates this on its own while the save is in flight
                        // our own ProgressBar: Glance's indicator ignores its color in the moving (indeterminate) style
                        val ink = m.onColor().toArgb()
                        AndroidRemoteViews(
                            android.widget.RemoteViews(LocalContext.current.packageName, app.moodlink.R.layout.widget_progress).apply {
                                // Android 12+; older phones keep the system color
                                if (android.os.Build.VERSION.SDK_INT >= 31)
                                    setColorStateList(app.moodlink.R.id.progress, "setIndeterminateTintList", android.content.res.ColorStateList.valueOf(ink))
                            },
                            GlanceModifier.width(120.dp).height(8.dp),
                        )
                    } else Box(
                        GlanceModifier.cornerRadius(20.dp).background(Color.White).padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (ok) "Add a secondary mood?" else "Tap to try again",
                            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ColorProvider(Ink)))
                    }
                }
            }
        }
        Spacer(GlanceModifier.height(6.dp))
        Box(
            GlanceModifier.fillMaxWidth().cornerRadius(14.dp).background(Color(0xFFEEEEEE)).padding(vertical = 10.dp)
                .clickable(actionRunCallback<DismissPromptAction>()),
            contentAlignment = Alignment.Center,
        ) {
            Text("Dismiss", style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ColorProvider(Color(0xFF555555))))
        }
    }
}

class LogMoodAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val mood = Mood.of(parameters[MoodKey]) ?: return
        val s = Session(context)
        // instant feedback: the card for this mood comes up right away with a progress bar while it saves
        s.widgetPrompt = "saving:${mood.key}"
        refreshTrackerWidget(context)
        val result = try {
            Api(s).logMood(mood)
            "ok:${mood.key}:${System.currentTimeMillis()}"
        } catch (e: Exception) {
            android.util.Log.w("Moodlink", "widget log failed", e)
            "err:${mood.key}:${System.currentTimeMillis()}"
        }
        // if it was dismissed while saving, stay dismissed
        if (s.widgetPrompt == "saving:${mood.key}") s.widgetPrompt = result
        refreshTrackerWidget(context)
        app.moodlink.notify.MoodNotifier.refresh(context)
    }
}

class DismissPromptAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        Session(context).widgetPrompt = ""
        refreshTrackerWidget(context)
    }
}

class TrackerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TrackerWidget()
}
