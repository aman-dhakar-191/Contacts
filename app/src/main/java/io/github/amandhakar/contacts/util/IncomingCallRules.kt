package io.github.amandhakar.contacts.util

/** Pure rules for incoming calls, kept apart from Android so they can be unit tested. */
object IncomingCallRules {
    /** UsageEvents.Event.ACTIVITY_RESUMED (same value as the old MOVE_TO_FOREGROUND). */
    const val RESUMED = 1

    /** Values of NotificationManager.INTERRUPTION_FILTER_*. */
    const val FILTER_UNKNOWN = 0
    const val FILTER_ALL = 1

    /** The app whose screen was opened last, from usage events in time order (package to event type), or null. */
    fun foregroundPackage(events: List<Pair<String, Int>>): String? =
        events.lastOrNull { it.second == RESUMED }?.first

    /**
     * Whether a ringing call should open the full call screen by itself.
     * Locked or screen off: yes (the lock screen is not "another app").
     * Unlocked: yes only when the app in front is a home screen or this app. When that can't be told
     * (no usage access), no: the heads-up stays, so a call never covers what you are doing.
     */
    fun shouldOpenCallScreen(
        enabled: Boolean,
        locked: Boolean,
        screenOn: Boolean,
        foreground: String?,
        ownPackage: String,
        homePackages: Set<String>,
    ): Boolean = when {
        !enabled -> false
        locked || !screenOn -> true
        foreground == null -> false
        foreground == ownPackage -> true
        else -> foreground in homePackages
    }

    /**
     * Whether this app has to ring the call itself because Do Not Disturb would keep it silent.
     * [systemAllows] is Android's own answer for this caller when it could be asked (null when not):
     * if Android already lets the call ring through, ringing here too would ring twice.
     */
    fun shouldRingThroughDnd(marked: Boolean, interruptionFilter: Int, systemAllows: Boolean?): Boolean = when {
        !marked -> false
        interruptionFilter == FILTER_ALL || interruptionFilter == FILTER_UNKNOWN -> false
        systemAllows == true -> false
        else -> true
    }
}
