package app.mrm.fontlens.utils

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process

/** Full process restart (fresh Application, theme, repository state). Persist everything before calling. */
object AppRestart {
    fun restart(activity: Activity) {
        val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (intent == null) { activity.recreate(); return }
        activity.startActivity(intent)
        activity.finishAffinity()
        Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 400)
    }
}
