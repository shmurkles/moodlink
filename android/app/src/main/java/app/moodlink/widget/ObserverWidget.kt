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
import androidx.glance.appwidget.cornerRadius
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
        // Whole widget takes the mood's color, so it reads at a glance.
        val bg = mood?.color ?: Color(0xFFF2F2F2)
        val fg = ColorProvider(mood?.onColor() ?: Color(0xFF1F1F1F))
        Column(
            GlanceModifier.fillMaxSize().background(ColorProvider(bg)).cornerRadius(16.dp).padding(10.dp)
                .clickable(actionStartActivity<MainActivity>()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                !s.loggedIn || s.role != "observer" ->
                    Text("Open Moodlink to sign in", style = TextStyle(textAlign = TextAlign.Center))
                s.watchId.isEmpty() ->
                    Text("Add someone with an invite code", style = TextStyle(textAlign = TextAlign.Center))
                else -> {
                    Text(mood?.label ?: "No check-ins yet",
                        style = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = fg))
                    val tagList = s.watchTags.split(',')
                    // how she feels, then body symptoms on their own tinted pill so the two don't blur together
                    val feel = moodTagsText(tagList)
                    if (feel.isNotEmpty()) {
                        Text(feel, maxLines = 2, style = TextStyle(fontSize = 12.sp, textAlign = TextAlign.Center, color = fg))
                    }
                    val body = bodyTagsText(tagList)
                    if (body.isNotEmpty()) {
                        Spacer(GlanceModifier.height(3.dp))
                        Text("body: $body", maxLines = 1,
                            modifier = GlanceModifier.background(ColorProvider(Color.Black.copy(alpha = 0.16f)))
                                .cornerRadius(8.dp).padding(horizontal = 7.dp, vertical = 2.dp),
                            style = TextStyle(fontSize = 11.sp, fontStyle = FontStyle.Italic, color = fg))
                    }
                    if (s.watchNote.isNotBlank()) {
                        Text("“${s.watchNote.take(60)}”", maxLines = 2,
                            style = TextStyle(fontSize = 11.sp, textAlign = TextAlign.Center, color = fg))
                    }
                    if (mood != null) Text(relativeTime(s.watchAt), style = TextStyle(fontSize = 10.sp, color = fg))
                    Spacer(GlanceModifier.height(6.dp))
                    // one tap sends her a "mood update?" push (same as the app's Reminder button)
                    Text("Remind",
                        modifier = GlanceModifier.background(ColorProvider(Color.White.copy(alpha = 0.9f)))
                            .cornerRadius(12.dp).padding(horizontal = 14.dp, vertical = 5.dp)
                            .clickable(actionRunCallback<RemindAction>()),
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = ColorProvider(Color(0xFF1F1F1F))))
                }
            }
        }
    }
}

/** Widget "Remind" button: sends the watched person a mood-update reminder and confirms with a toast. */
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
