# Contacts: product overview

![Recents with call categories, the in-call screen while recording, and the call identifier rules](docs/images/screens.jpg)

Contacts is a personal Android phone app: contacts, dialer, call history, the incoming and
in-call screens, call recording and a rule-based call identifier, in one app that replaces the
phone's own dialer. It is installed from the private app store
([private-app-store](https://github.com/aman-dhakar-191/private-app-store)) and is an
experimental pre-release.

> The pictures here are illustrations drawn from the app's Compose code (its colours, layout and
> labels), not screenshots from a phone. Names and numbers in them are made up.

## Who it's for

One person who wants a phone app that does what the stock dialer won't: record calls where the
phone allows it, label spam and delivery calls by rules they write, ring chosen people through
Do Not Disturb, and keep everything on the phone. It's built and tested on a POCO X6 (HyperOS),
and works on Android 10 and newer.

## Features

### Contacts
- Uses the phone's own contacts database, so Google contacts synced to the phone appear and
  edits sync back. Choose which accounts to show and where new contacts are saved.
- Search, labels (groups), favorites with photos, add, edit and delete.
- **Each number shown once**: duplicates across linked accounts are collapsed, and Edit has a
  *Remove duplicates* button.
- **Merge duplicate contacts**, vCard (.vcf) import and export.
- **Prefilled names**: adding a contact from a call fills the name from caller ID or a name the
  app remembered for that caller.

### Dialer and calls
- Keypad with **T9 name search**, speed dial (long-press 1 to 9) and a dual-SIM picker.
- **Incoming-call screen** with one swipeable button: up to answer, down to decline. It opens by
  itself when no app is in front (with usage access).
- **In-call screen**: mute, keypad (shows what you press and matches contacts), speaker or
  audio route picker (Bluetooth, wired), hold, record, swap for a second call.
- **Ear detection**: the screen turns off at your ear while on the earpiece.
- **Live call notification** with Speaker, Mute and End, the call's category and photo; on
  Android 16 it shows as a Live Update chip in the status bar.
- **Calling countdown**: a swipe to call can wait a few seconds (set in Settings) so a mistake
  can be cancelled.
- **Ring through Do Not Disturb** for contacts you choose.
- **Caller screen customization**: a background and photo for everyone, or per contact.

### Call history
- Filters (all, missed, incoming, outgoing), grouped by day, per-number call details.
- **Swipe actions** you choose for left and right (call, message, WhatsApp, favorite, view
  contact), with guards against the system's edge gestures. A tap opens details; it never dials.
- Block numbers (system block list), delete entries, missed-call notification with *Call back*.

### Call recording
Android doesn't let ordinary apps capture the other person's voice on most phones, so the app
finds out what the phone allows instead of guessing:
- **Recording test**: records 3 seconds from every audio input during a call, measures the
  level, and lets you pick the input that works.
- **Silence check** on every recording, switching inputs when one is silent and deleting a
  recording that stays silent.
- **Auto-record rules**: all calls, unknown numbers, or an auto-record list.
- **Labels** on each recording: what it captured (call audio or microphone) and the route.
- **Accessibility helper**: a small helper service the recording relies on. The app notices when
  Android stops running it, tells you on the call screen, and can restart it after updates.
- **Recording log** kept on the phone, with a Copy button; it never holds numbers or names.

See the [README](README.md#call-recording) for the full details.

### Call identifier
- Rules put calls into categories (Spam, Business, Delivery, Personal or your own). Each rule has
  conditions that must all be true: number pattern, hidden number, in contacts or not, label,
  name contains, call type, short calls, N calls within H hours, time of day, and what you did
  with that number's past calls (answered, declined, missed, called back, answer rate).
- Rules are checked top to bottom; the first match wins. A **manual flag** always wins.
- **"This is wrong"** reports per rule, a **processing log**, and **export and import** of rules
  as JSON (never any phone numbers).
- Shown in Recents, on the call screen as a large label, and in the incoming-call notification.

![Swipe up to answer on the incoming-call screen](docs/images/swipe-to-answer.gif)

## How it works

```
MainActivity (Compose UI: Favorites, Recents, Contacts, Keypad, Settings)
  └─ AppViewModel ── ContactsRepo, CallLogRepo, BlockedRepo, RecordingsRepo, Prefs
InCallService (CallService) ── CallHub (calls + audio state as flows)
  ├─ InCallActivity: incoming and in-call screens
  ├─ Notifications: incoming (full-screen intent), ongoing call, missed call
  ├─ ProximityScreen: wake lock that turns the screen off at the ear
  └─ RecorderService: foreground microphone service, input chain, silence check
AccessibilityHelper (own process) ── needed on some phones for call audio
identifier/ ── Engine (plain Kotlin rules engine), Store, HistoryStats, RuleExchange
```

- **Default phone app.** Calls only route through the app once it's set as the default phone
  app; Android then binds its `InCallService`.
- **Data** stays in Android's own stores (contacts, call log, block list). App settings,
  identifier rules, flags and logs are kept on the phone.
- **Identifier engine** (`identifier/Engine.kt`) is plain Kotlin and unit tested; rules from a
  file are treated as untrusted (patterns only see the first 32 characters of a number).

## Tech stack

| Part | Choice |
| --- | --- |
| Language and UI | Kotlin, Jetpack Compose, Material 3 (fixed green brand theme, light and dark) |
| Telephony | Android Telecom `InCallService`, `ContactsContract`, `CallLog`, `BlockedNumberContract` |
| Recording | `MediaRecorder` in a foreground microphone service |
| Diagnostics | Firebase Crashlytics and Analytics (can be turned off in Settings) |
| Package | `io.github.amandhakar.contacts`, minSdk 29, targetSdk 35 |
| CI | GitHub Actions: tests and a debug APK on every push and PR; signed release workflow |

## Build and release

```sh
./gradlew testDebugUnitTest assembleDebug
```

Releases: run **Actions → Release** on `main` (or push a `vX.Y.Z` tag). The workflow builds a
signed APK and publishes a GitHub release, which the private app store picks up. Signing
details are in the [README](README.md#signing-key).

## Permissions and privacy

| Permission | Why |
| --- | --- |
| Contacts, call log, phone state, make and answer calls | Being the phone app |
| Microphone, foreground microphone service | Call recording |
| Notifications, full-screen intent, promoted notifications | Incoming and ongoing call notifications, Live Updates |
| Usage access | Opening the call screen by itself when you're on the home screen |
| Do Not Disturb access | Ringing chosen contacts through DND |
| Accessibility service | The recording helper on phones that need it |
| Bluetooth connect, modify audio settings, wake lock, vibrate | Audio routes, speaker, ear detection, ringing |
| Write secure settings (optional, granted by `adb`) | Switching its own accessibility helper off and on after updates |

- Recordings, identifier rules, flags and logs stay on the phone.
- Firebase receives crash reports and anonymous usage events only (screen names, which input
  recorded, counts, error types). Never names, numbers, emails, accounts or call content.
- Many places require everyone on a call to agree to being recorded.

## Known limits

- Whether the other person's voice can be recorded depends on the phone; on many it can't.
- With Bluetooth or wired earphones only your own voice is recorded.
- Android stops the accessibility helper on every app update; restarting it automatically needs
  a one-time `adb` grant.
- Without your own signing key, releases use a public experimental key, so switching keys later
  means uninstalling first.

## Roadmap

No planned features are recorded in the repo right now; work has been driven by issues found in
daily use (recording reliability, call screen polish, the identifier).
