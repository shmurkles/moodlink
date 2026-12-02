package app.moodlink.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.moodlink.Api
import app.moodlink.Session

/** Every ~15 min: sync the latest mood from the server (in case of reinstall/other device), redraw, remind if stale. */
class StatusWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val s = Session(applicationContext)
        if (!s.loggedIn || s.role != "tracker") return Result.success()
        runCatching { Api(s).refreshMyMood() }
        MoodNotifier.refresh(applicationContext)
        return Result.success()
    }
}
