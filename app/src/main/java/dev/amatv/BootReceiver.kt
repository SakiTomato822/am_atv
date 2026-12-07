package dev.amatv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The car forgets this app as a media source on every boot and only learns it again once the process runs.
 * Starting at boot puts it back before anyone opens the app, and carries on the song that was playing at power-off.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        (context.applicationContext as AmAtvApplication).startAfterBoot(pending::finish)
    }
}
