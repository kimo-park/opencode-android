package ai.opencode.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import ai.opencode.android.util.Logs

class OcApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Logs.init(this)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVER, getString(R.string.channel_server), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_server_desc)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_GENERAL, getString(R.string.channel_general), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = getString(R.string.channel_general_desc)
            },
        )
    }

    companion object {
        const val CHANNEL_SERVER = "server"
        const val CHANNEL_GENERAL = "general"
    }
}