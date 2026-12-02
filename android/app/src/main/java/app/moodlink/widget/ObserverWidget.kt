package app.moodlink.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.cornerRadius
import androidx.glance.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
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
import app.moodlink.relativeTime
import app.moodlink.bodyTagsText
import app.moodlink.moodTagsText
import android.widget.Toast
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.text.FontStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Shows the watched person's current mood. Refreshed by FCM push, or every 30 min as a fallback. */
class ObserverWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val s = Session(context)
        if (s.loggedIn && s.role == "observer") {
            // Best effort refresh; fall back to the cached values on failure.
            withTimeoutOrNull(8_000) { runCatching { Api(s).refreshWatchCache() } }
        }
        provideContent { Content(s) }
    }

    @Composable
    private fun Content(s: Session) {
        val mood = Mood.of(s.watchMood)
        val ink = Color(0xFF1F1F1F)
        // Same look as the tracker's widget: light frame with the rising wave bands in the mood's color,
        // the mood on a solid card with a darker edge, and a grey button underneath.
        val waveColor = mood?.color?.toArgb() ?: s.dayColorArgb.takeIf { it != 0L }?.toInt() ?: 0xFFB0BEC5.toInt()
        Box(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFFFAFAFA))).cornerRadius(16.dp)) {
            AndroidRemoteViews(WidgetWaves.remoteViews(LocalContext.current, waveColor), GlanceModifier.fillMaxSize())
            Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
                when {
                    !s.loggedIn || s.role != "observer" -> Message("Open Moodlink to sign in")
                    s.watchId.isEmpty() -> Message("Add someone with an invite code")
                    else -> {
                        MoodCard(s, mood)
                        Spacer(GlanceModifier.height(6.dp))
                        // one tap sends a "mood update?" push (same as the app's reminder button)
                        Box(
                            GlanceModifier.fillMaxWidth().cornerRadius(14.dp).background(Color(0xFFEEEEEE)).padding(vertical = 10.dp)
                                .clickable(actionRunCallback<RemindAction>()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Send a reminder", style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ColorProvider(Color(0xFF555555))))
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Message(text: String) {
        Box(
            GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(14.dp).background(Color.White).padding(12.dp)
                .clickable(actionStartActivity<MainActivity>()),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = TextStyle(fontSize = 14.sp, textAlign = TextAlign.Center, color = ColorProvider(Color(0xFF1F1F1F))))
        }
    }

    @Composable
    private fun ColumnScope.MoodCard(s: Session, mood: Mood?) {
        val fill = mood?.color ?: Color(0xFFE6E6E6)
        val fg = ColorProvider(mood?.onColor() ?: Color(0xFF616161))
        // darker edge around the solid fill, like the selected tile
        Box(
            GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(14.dp)
                .background(if (mood != null) lerp(fill, Color.Black, 0.28f) else fill).padding(3.dp)
                .clickable(actionStartActivity<MainActivity>()),
        ) {
            Column(
                GlanceModifier.fillMaxSize().cornerRadius(11.dp).background(fill).padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(mood?.label ?: "No check-ins yet",
                    style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = fg, textAlign = TextAlign.Center))
                val tagList = s.watchTags.split(',')
                val feel = moodTagsText(tagList)
                if (feel.isNotEmpty()) {
                    Spacer(GlanceModifier.height(2.dp))
                    Text(feel, maxLines = 2, style = TextStyle(fontSize = 13.sp, textAlign = TextAlign.Center, color = fg))
                }
                // body symptoms on their own tinted pill so the two don't blur together
                val body = bodyTagsText(tagList)
                if (body.isNotEmpty()) {
                    Spacer(GlanceModifier.height(4.dp))
                    Text("body: $body", maxLines = 1,
                        modifier = GlanceModifier.background(ColorProvider(Color.Black.copy(alpha = 0.16f)))
                            .cornerRadius(8.dp).padding(horizontal = 7.dp, vertical = 2.dp),
                        style = TextStyle(fontSize = 11.sp, fontStyle = FontStyle.Italic, color = fg))
                }
                if (s.watchNote.isNotBlank()) {
                    Spacer(GlanceModifier.height(2.dp))
                    Text("“${s.watchNote.take(60)}”", maxLines = 2,
                        style = TextStyle(fontSize = 11.sp, textAlign = TextAlign.Center, color = fg))
                }
                if (mood != null) {
                    Spacer(GlanceModifier.height(4.dp))
                    Text(relativeTime(s.watchAt), style = TextStyle(fontSize = 11.sp, color = fg))
                }
            }
        }
    }
}

/** Widget "Send a reminder" button: sends the watched person a mood-update reminder and confirms with a toast. */
class RemindAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val s = Session(context)
        if (!s.loggedIn || s.watchId.isEmpty()) return
        val msg = runCatching { Api(s).nudge(s.watchId, "update"); "Reminder sent" }
            .getOrElse { it.message ?: "Couldn't send reminder" }
        withContext(Dispatchers.Main) { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }
}

class ObserverWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ObserverWidget()
}
