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
import app.moodlink.tagsText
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
                    Text(s.watchName, style = TextStyle(fontSize = 12.sp, color = fg))
                    Text(mood?.label ?: "No check-ins yet",
                        style = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = fg))
                    val tags = tagsText(s.watchTags)
                    if (tags.isNotEmpty()) {
                        Text(tags, maxLines = 2, style = TextStyle(fontSize = 12.sp, textAlign = TextAlign.Center, color = fg))
                    }
                    if (s.watchNote.isNotBlank()) {
                        Text("“${s.watchNote.take(60)}”", maxLines = 2,
                            style = TextStyle(fontSize = 11.sp, textAlign = TextAlign.Center, color = fg))
                    }
                    if (mood != null) Text(relativeTime(s.watchAt), style = TextStyle(fontSize = 10.sp, color = fg))
                }
            }
        }
    }
}

class ObserverWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ObserverWidget()
}
