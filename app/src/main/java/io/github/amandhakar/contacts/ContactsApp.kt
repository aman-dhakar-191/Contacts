package io.github.amandhakar.contacts

import android.app.Application
import io.github.amandhakar.contacts.call.Notifications

class ContactsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The Accessibility helper's own process needs none of this; keeping it bare keeps it from crashing or being killed.
        if (getProcessName().endsWith(":a11y")) return
        Notifications.createChannels(this)
        io.github.amandhakar.contacts.call.AudioRoutes.showNames = io.github.amandhakar.contacts.data.Prefs(this).bluetoothNames
        io.github.amandhakar.contacts.util.Telemetry.init(this)
        io.github.amandhakar.contacts.call.AccessibilityHelper.repairIfStopped(this, "found when the app started")
    }
}
