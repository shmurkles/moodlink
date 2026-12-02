package app.moodlink.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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

private val MoodKey = ActionParameters.Key<String>("mood")

/** 3x3 grid of moods on the home screen; one tap logs it. */
class TrackerWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val s = Session(context)
        provideContent { Content(s) }
    }

    @Composable
    private fun Content(s: Session) {
        val bg = ColorProvider(Color(0xFFFFFBF5))
        if (!s.loggedIn || s.role != "tracker") {
            Box(GlanceModifier.fillMaxSize().background(bg).clickable(actionStartActivity<MainActivity>()),
                contentAlignment = Alignment.Center) {
                Text("Open Moodlink to sign in as a tracker", style = TextStyle(textAlign = TextAlign.Center))
            }
            return
        }
        val current = Mood.of(s.myMood)
        Column(GlanceModifier.fillMaxSize().background(bg).padding(8.dp).cornerRadius(16.dp)) {
            Text(
                current?.let { "${it.label} · ${relativeTime(s.myMoodAt)}  ›" } ?: "How are you?  ›",
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                modifier = GlanceModifier.padding(start = 4.dp, bottom = 4.dp).clickable(actionStartActivity<MainActivity>()),
            )
            // 2 columns x 3 rows of color tiles; one tap logs the mood. Details are added in the app.
            Mood.entries.chunked(2).forEach { row ->
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    row.forEach { m ->
                        val sel = m == current
                        Box(
                            GlanceModifier.defaultWeight().fillMaxHeight().padding(3.dp)
                                .cornerRadius(12.dp)
                                .background(if (sel) m.color else m.color.copy(alpha = 0.25f))
                                .clickable(actionRunCallback<LogMoodAction>(actionParametersOf(MoodKey to m.key))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                m.label,
                                style = TextStyle(
                                    fontSize = 14.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    color = ColorProvider(if (sel) m.onColor() else Color(0xFF1F1F1F)),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

class LogMoodAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val mood = Mood.of(parameters[MoodKey]) ?: return
        val s = Session(context)
        try {
            Api(s).logMood(mood)
        } catch (e: Exception) {
            android.util.Log.w("Moodlink", "widget log failed", e)
            // TODO: queue offline check-ins and retry with WorkManager
        }
        TrackerWidget().update(context, glanceId)
        app.moodlink.notify.MoodNotifier.refresh(context)
    }
}

class TrackerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TrackerWidget()
}
