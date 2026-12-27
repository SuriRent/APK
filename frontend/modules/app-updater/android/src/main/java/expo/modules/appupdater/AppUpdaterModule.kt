package expo.modules.appupdater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.net.HttpURLConnection
import java.net.URL

private const val ACTION = "sr.surirent.kiosk.UPDATE_RESULT"

/** Reads the installed versionCode and installs a downloaded APK via PackageInstaller. */
class AppUpdaterModule : Module() {
  private val context: Context
    get() = appContext.reactContext ?: throw IllegalStateException("React context lost")

  override fun definition() = ModuleDefinition {
    Name("AppUpdater")

    Function("versionCode") {
      val p = context.packageManager.getPackageInfo(context.packageName, 0)
      if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toDouble() else p.versionCode.toDouble()
    }

    // Starts the download+install in the background; Android shows its own confirmation.
    Function("install") { url: String ->
      val app = context.applicationContext
      Thread {
        try {
          val installer = app.packageManager.packageInstaller
          val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
          installer.openSession(id).use { session ->
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
              connectTimeout = 15000
              readTimeout = 60000
              instanceFollowRedirects = true
            }
            conn.inputStream.use { input ->
              session.openWrite("update.apk", 0, -1).use { out ->
                input.copyTo(out)
                session.fsync(out)
              }
            }
            registerReceiver(app)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val intent = Intent(ACTION).setPackage(app.packageName)
            session.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
          }
        } catch (e: Exception) {
          android.util.Log.w("AppUpdater", "install failed", e)
        }
      }.start()
    }
  }

  private fun registerReceiver(app: Context) {
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(c: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
          @Suppress("DEPRECATION")
          val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
          confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          if (confirm != null) c.startActivity(confirm)
          return
        }
        try { c.unregisterReceiver(this) } catch (_: Exception) {}
      }
    }
    val filter = IntentFilter(ACTION)
    if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
    else app.registerReceiver(receiver, filter)
  }
}
