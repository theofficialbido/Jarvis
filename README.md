# Jarvis

A voice-first personal assistant for Android. It reads and ranks your notifications, and plans, reminds and acts for you through the phone's calendar, my ToDo and BudgetSync apps, and WhatsApp, in English or Arabic.

## The problem

My phone gets a constant stream of notifications, and the few that matter (a message waiting on an answer, a bill due today) are buried under promotions and group chatter. Acting on them means jumping between WhatsApp, the calendar, my todo list and my budget app. Jarvis sits on top of all of them: it ranks every notification by urgency and whether it needs action, and I can talk to it at any time ("remind me at six to call Mum back", "how much have I spent on food this month", "reply that I'll be late") and it does the work with the right app. Anything risky, like sending a message or logging money, waits for my OK.

## What's inside

```
app/src/main/kotlin/com/bido/jarvis/
├── agent/          Claude tool-use loop, system prompt, conversation state, cost tracking
│   └── tools/      The tools Claude can call: calendar, ToDo, BudgetSync, reminders, inbox, WhatsApp, memory
├── notify/         Notification listener, cached reply actions, Jarvis's own notifications
├── triage/         Background job that ranks new notifications with Claude Haiku
├── reminders/      Exact alarms, snooze, rescheduling after reboot
├── voice/          Push-to-talk sheet, speech recognition and text-to-speech, Quick Settings tile, widget
├── ui/             Inbox, Chat and Settings screens
└── data/           Room database, settings (API key kept encrypted with the Android Keystore), memory
```

- **Agent:** sends the conversation to Claude with about 20 tool definitions, runs the tools Claude asks for and loops until it answers. Tools marked "confirm" (sending WhatsApp messages, logging expenses, deleting events) never run inside the loop. They become a card you confirm by tapping or saying yes.
- **Inbox:** a `NotificationListenerService` keeps notifications from the apps you choose. A WorkManager job batches them to Claude Haiku, which returns priority (urgent, today, later, noise), whether action is needed, a one-line summary and a suggested command.
- **App integrations:** ToDo and BudgetSync expose a small `ContentProvider.call()` API protected by a signature permission, so only apps signed with my key can use it. WhatsApp replies go through the notification's own reply action; new chats open WhatsApp with the message filled in.
- **Voice:** push-to-talk from the assistant gesture (long-press power), a Quick Settings tile, a widget or a shortcut. Recognition can run in English or one of eight Arabic dialects, and replies are read in the matching voice. On a locked phone nothing runs until you unlock.

## Built with

- **Kotlin** and **Jetpack Compose** (Material 3) for the app and UI
- **Claude API** through the official **Anthropic Java SDK**: Claude Sonnet 5.5 (or Opus 5.5) for the agent, Claude Haiku 5.5 for ranking notifications, with prompt caching and structured outputs
- **Room** for the inbox, reminders and usage data
- **WorkManager** for background notification ranking
- **Android platform APIs:** NotificationListenerService, SpeechRecognizer, TextToSpeech, CalendarContract, ContactsContract, AlarmManager, Android Keystore, TileService, App Widgets
- **JUnit** and kotlinx-coroutines-test for unit tests
- **Gradle** (Kotlin DSL) with a version catalog

## What I learned

- Reading other apps' notifications with NotificationListenerService, and replying through a notification's own reply action, which is how WhatsApp can be automated without an API.
- Building a tool-use agent loop on the Claude API (Java SDK from Kotlin): tool schemas, returning all tool results in one message, prompt caching, structured outputs for notification ranking.
- Keeping risky actions safe: confirmations enforced in code, outside the model; impossible actions rejected before asking; unlock required on the lock screen.
- App-to-app APIs between my own apps with a signature permission and ContentProvider.call(), which does NOT enforce the manifest permission by itself.
- Android voice: SpeechRecognizer, TextToSpeech, being the default assistant via ACTION_ASSIST, Quick Settings tiles and widgets.
- Arabic support: dialect-specific recognition, normalising Arabic spelling (alef forms, ta marbuta, diacritics), and that "ايه؟" means "what?" in Egyptian.
- Using a cheap model for bulk work (Haiku for ranking) and a stronger one for the agent (Sonnet), and tracking what it costs.

## Installation and running

1. **Prerequisites**
   - JDK 17
   - Android SDK with platform 35 (Android Studio installs it), and `adb` from platform-tools
   - An Android phone running Android 8.0 or newer, with USB debugging on
   - A Claude API key from [console.anthropic.com](https://console.anthropic.com)
   - Optional: my [ToDo](https://github.com/theofficialbido/ToDo) and [BudgetSync](https://github.com/theofficialbido/BudgetTracker) apps for the todo and budget tools. They must be signed with the same key as Jarvis (all three use the local debug keystore).

2. **Clone the repo**
   ```bash
   git clone https://github.com/theofficialbido/Jarvis.git
   cd Jarvis
   ```

3. **Point Gradle at your Android SDK.** Create `local.properties` in the project root (it is git-ignored):
   ```properties
   # Windows
   sdk.dir=C:/Users/<you>/AppData/Local/Android/Sdk
   # macOS:  sdk.dir=/Users/<you>/Library/Android/sdk
   # Linux:  sdk.dir=/home/<you>/Android/Sdk
   ```
   Gradle downloads all other dependencies on the first build.

4. **Configuration.** There is no `.env` file. The Claude API key is entered in the app (Settings, Claude API key) and stored encrypted on the phone. Nothing secret is in the repo.

5. **Build and install**
   ```bash
   # Windows
   gradlew.bat :app:assembleRelease
   adb install -r app\build\outputs\apk\release\app-release.apk

   # macOS / Linux
   ./gradlew :app:assembleRelease
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
   The release build is signed with `~/.android/debug.keystore` so it can talk to ToDo and BudgetSync. If that file doesn't exist yet, build any debug app once (or run `./gradlew :app:assembleDebug`) to create it.

6. **First run on the phone.** Open Jarvis and go to Settings:
   - paste your Claude API key
   - work through the Setup list: microphone, calendar, contacts and notification permissions, notification access, and (optional) Jarvis as the default digital assistant so a long-press of the power button opens it
   - choose which apps' notifications Jarvis watches, and your language (English or Arabic and your dialect)
   - optionally add the Jarvis tile to Quick Settings and the widget to your home screen

7. **Run the tests**
   ```bash
   # Windows
   gradlew.bat :app:testDebugUnitTest
   # macOS / Linux
   ./gradlew :app:testDebugUnitTest
   ```
