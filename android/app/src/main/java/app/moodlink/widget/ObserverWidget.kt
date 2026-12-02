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
import app.moodlink.relativeTime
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
        val bg = mood?.color?.copy(alpha = 0.22f) ?: Color(0xFFF2F2F2)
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
                    Text(mood?.emoji ?: "·", style = TextStyle(fontSize = 40.sp))
                    Text(s.watchName, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                    Text(
                        if (mood != null) "${mood.label} · ${relativeTime(s.watchAt)}" else "No check-ins yet",
                        style = TextStyle(fontSize = 12.sp),
                    )
                    if (s.watchNote.isNotBlank()) {
                        Text("“${s.watchNote.take(60)}”", maxLines = 2,
                            style = TextStyle(fontSize = 11.sp, textAlign = TextAlign.Center))
                    }
                }
            }
        }
    }
}

class ObserverWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ObserverWidget()
}
