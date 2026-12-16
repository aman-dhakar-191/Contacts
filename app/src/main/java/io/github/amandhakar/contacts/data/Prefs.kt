package io.github.amandhakar.contacts.data

import android.content.Context

enum class SwipeAction(val label: String, val key: String) {
    CALL("Call", "call"),
    MESSAGE("Message", "message"),
    VIEW_CONTACT("View contact", "view"),
    FAVORITE("Favorite", "favorite"),
    WHATSAPP("WhatsApp", "whatsapp"),
    NONE("None", "none");

    companion object {
        fun fromKey(key: String): SwipeAction = values().firstOrNull { it.key == key } ?: NONE
        fun fromStringOrDefault(value: String?, fallback: String): SwipeAction = fromKey(value ?: fallback)
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** One global gesture mapping shared by Recents and Contacts. */
    var swipeLeftAction: SwipeAction
        get() = SwipeAction.fromKey(sp.getString("swipe_left_action", "message") ?: "message")
        set(v) = sp.edit().putString("swipe_left_action", v.key).apply()

    var swipeRightAction: SwipeAction
        get() = SwipeAction.fromStringOrDefault(sp.getString("swipe_right_action", "call"), "call")
        set(v) = sp.edit().putString("swipe_right_action", v.key).apply()

    /** Percentage of the full contact row width required to execute a swipe action. */
    var swipeActionThresholdPercent: Int
        get() = sp.getInt("swipe_action_threshold_percent", 60).coerceIn(30, 90)
        set(v) = sp.edit().putInt("swipe_action_threshold_percent", v.coerceIn(30, 90)).apply()

    /** A call started by a swipe waits a few seconds with a Cancel bar, so an accidental swipe doesn't dial. */
    var swipeCallUndo: Boolean
        get() = sp.getBoolean("swipe_call_undo", true)
        set(v) = sp.edit().putBoolean("swipe_call_undo", v).apply()

    /** How many seconds that Cancel bar waits before the call goes out. */
    var swipeCallUndoSeconds: Int
        get() = io.github.amandhakar.contacts.util.SwipeGestures.callUndoSeconds(sp.getInt("swipe_call_undo_seconds", 3))
        set(v) = sp.edit().putInt("swipe_call_undo_seconds", io.github.amandhakar.contacts.util.SwipeGestures.callUndoSeconds(v)).apply()

    /** Optional caller-screen wallpaper and fallback avatar. Persisted document URIs are read-only. */
    var callerBackgroundUri: String?
        get() = sp.getString("caller_background_uri", null)
        set(v) = sp.edit().putString("caller_background_uri", v).apply()

    var callerFallbackPhotoUri: String?
        get() = sp.getString("caller_fallback_photo_uri", null)
        set(v) = sp.edit().putString("caller_fallback_photo_uri", v).apply()

    /** Per-contact caller-screen images, keyed by the Android Contacts contact ID. */
    fun contactCallerBackgroundUri(contactId: Long): String? =
        sp.getString("contact_caller_bg_$contactId", null)

    fun setContactCallerBackgroundUri(contactId: Long, uri: String?) {
        sp.edit().apply {
            if (uri == null) remove("contact_caller_bg_$contactId")
            else putString("contact_caller_bg_$contactId", uri)
        }.apply()
    }

    fun contactCallerPhotoUri(contactId: Long): String? =
        sp.getString("contact_caller_photo_$contactId", null)

    fun setContactCallerPhotoUri(contactId: Long, uri: String?) {
        sp.edit().apply {
            if (uri == null) remove("contact_caller_photo_$contactId")
            else putString("contact_caller_photo_$contactId", uri)
        }.apply()
    }

    var callerShowCallLabel: Boolean
        get() = sp.getBoolean("caller_show_call_label", true)
        set(v) = sp.edit().putBoolean("caller_show_call_label", v).apply()

    var callerNameSizeSp: Int
        get() = sp.getInt("caller_name_size_sp", 30).coerceIn(24, 36)
        set(v) = sp.edit().putInt("caller_name_size_sp", v.coerceIn(24, 36)).apply()

    var callerAccentColor: String
        get() = sp.getString("caller_accent_color", "#7DFFA0") ?: "#7DFFA0"
        set(v) = sp.edit().putString("caller_accent_color", v).apply()

    var callerButtonStyle: String
        get() = sp.getString("caller_button_style", "circle") ?: "circle"
        set(v) = sp.edit().putString("caller_button_style", if (v == "rounded") "rounded" else "circle").apply()

    /** Lets AI agent apps (through the Agent Tools SDK) read contacts and the call log. Off by default. */
    var agentTools: Boolean
        get() = sp.getBoolean("agent_tools", false)
        set(v) = sp.edit().putBoolean("agent_tools", v).apply()

    /** Keeps missed calls in an inbox that allowed agent apps can read (Agent Tools SDK events). Off by default. */
    var agentEvents: Boolean
        get() = sp.getBoolean("agent_events", false)
        set(v) = sp.edit().putBoolean("agent_events", v).apply()

    /** Agent-placed calls open the full call screen like any other call. Off: only the live notification. */
    var agentCallFullScreen: Boolean
        get() = sp.getBoolean("agent_call_full_screen", false)
        set(v) = sp.edit().putBoolean("agent_call_full_screen", v).apply()

    var autoRecord: Boolean
        get() = sp.getBoolean("auto_record", false)
        set(v) = sp.edit().putBoolean("auto_record", v).apply()

    /** Also record every call from a number that is not in the contacts (and hidden numbers). */
    var recordUnknown: Boolean
        get() = sp.getBoolean("record_unknown", false)
        set(v) = sp.edit().putBoolean("record_unknown", v).apply()

    /** Numbers that are always recorded, one per line: key|number|label. See RecordRules. */
    var recordList: String
        get() = sp.getString("record_list", "") ?: ""
        set(v) = sp.edit().putString("record_list", v).apply()

    /** [AccountInfo.key]s of accounts whose contacts are not shown. Empty = show everything. */
    var hiddenAccounts: Set<String>
        get() = sp.getStringSet("hidden_accounts", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("hidden_accounts", v).apply()

    /** [AccountInfo.key] that new contacts are saved to (and so sync to); null = first Google account. */
    var defaultAccount: String?
        get() = sp.getString("default_account", null)
        set(v) = sp.edit().putString("default_account", v).apply()

    /** Send crash reports and anonymous usage to Firebase. On by default; the switch is in Settings. */
    var telemetry: Boolean
        get() = sp.getBoolean("telemetry", true)
        set(v) = sp.edit().putBoolean("telemetry", v).apply()

    /** Master switch of the call identifier (rules + manual flags). Off until the user turns it on. */
    var identifierOn: Boolean
        get() = sp.getBoolean("identifier_on", false)
        set(v) = sp.edit().putBoolean("identifier_on", v).apply()

    /** Bumped whenever identifier rules, categories or flags change, so cached results are redone. */
    var identifierVersion: Int
        get() = sp.getInt("identifier_version", 1)
        set(v) = sp.edit().putInt("identifier_version", v).apply()

    /** Remember the caller-ID name Android gives for unknown callers, to show it on later calls and in Recents. */
    var rememberCallerNames: Boolean
        get() = sp.getBoolean("remember_caller_names", true)
        set(v) = sp.edit().putBoolean("remember_caller_names", v).apply()

    /** Experimental: show the name of the connected Bluetooth device in calls. Needs the Bluetooth permission. */
    var bluetoothNames: Boolean
        get() = sp.getBoolean("bt_names", true)
        set(v) = sp.edit().putBoolean("bt_names", v).apply()

    /** When only the microphone can be recorded, switch to speaker so the other side is audible. */
    /**
     * Turn the speaker on when only a microphone input can record. Off by default: on some phones (POCO X6) the microphone
     * input already records both voices with the earpiece. New key, so it starts off once for everyone after the change.
     */
    var speakerForRecording: Boolean
        get() = sp.getBoolean("speaker_for_recording_v2", false)
        set(v) = sp.edit().putBoolean("speaker_for_recording_v2", v).apply()

    /** A [RecSource] enum name, or "auto". Set from the recording test. */
    var preferredSource: String
        get() = sp.getString("preferred_source", "auto") ?: "auto"
        set(v) = sp.edit().putString("preferred_source", v).apply()

    /** JSON of the last recording test, see RecordingProbe. */
    /** The input (enum name) that last made a call recording with sound on this phone; tried early next time. */
    /** Time of the newest app exit already written to the recording log. */
    var lastExitLogged: Long
        get() = sp.getLong("last_exit_logged", 0L)
        set(v) = sp.edit().putLong("last_exit_logged", v).apply()

    var lastWorkingSource: String?
        get() = sp.getString("last_working_source", null)
        set(v) = sp.edit().putString("last_working_source", v).apply()

    var lastProbe: String?
        get() = sp.getString("last_probe", null)
        set(v) = sp.edit().putString("last_probe", v).apply()

    /** Open the full call screen for an incoming call when no other app is in front (home screen, lock screen, screen off). */
    var autoOpenCallScreen: Boolean
        get() = sp.getBoolean("auto_open_call_screen", true)
        set(v) = sp.edit().putBoolean("auto_open_call_screen", v).apply()

    /** The "allow usage access" banner was dismissed, so it isn't shown again. */
    var usageAccessBannerDismissed: Boolean
        get() = sp.getBoolean("usage_access_banner_dismissed", false)
        set(v) = sp.edit().putBoolean("usage_access_banner_dismissed", v).apply()

    /** Contact IDs whose calls ring even while Do Not Disturb is on. */
    fun ringsThroughDnd(contactId: Long): Boolean =
        sp.getStringSet("dnd_bypass_ids", emptySet())?.contains(contactId.toString()) == true

    fun setRingsThroughDnd(contactId: Long, on: Boolean) {
        val now = sp.getStringSet("dnd_bypass_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        if (on) now += contactId.toString() else now -= contactId.toString()
        sp.edit().putStringSet("dnd_bypass_ids", now).apply()
    }

    /** The Do Not Disturb setting to put back after a call rang through it; -1 = nothing to put back. Kept here in case the app is killed mid-call. */
    var dndRestoreFilter: Int
        get() = sp.getInt("dnd_restore_filter", -1)
        set(v) { sp.edit().putInt("dnd_restore_filter", v).commit() }

    fun speedDial(slot: Int): Pair<String, String>? {
        val v = sp.getString("sd_$slot", null) ?: return null
        val i = v.indexOf('|')
        return if (i < 0) null else v.substring(0, i) to v.substring(i + 1)
    }

    fun setSpeedDial(slot: Int, name: String, number: String) =
        sp.edit().putString("sd_$slot", "${name.replace('|', ' ')}|$number").apply()

    fun clearSpeedDial(slot: Int) = sp.edit().remove("sd_$slot").apply()
}
