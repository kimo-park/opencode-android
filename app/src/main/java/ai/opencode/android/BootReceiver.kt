package ai.opencode.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ai.opencode.android.server.OcServerService
import ai.opencode.android.server.ServerConfig

/** Restarts the local server after a reboot when the user left autostart enabled. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!ServerConfig.get(context).autoStart) return
        OcServerService.start(context, OcServerService.ACTION_START)
    }
}