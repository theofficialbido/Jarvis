# Jarvis

A voice-first assistant for Android that ranks your notifications and gets things done through your calendar, reminders, ToDo, BudgetSync and WhatsApp, in English or Arabic. Powered by Claude.

![Platform](https://img.shields.io/badge/platform-Android-3DDC84) ![Min Android](https://img.shields.io/badge/Android-8.0%2B-blue) ![License](https://img.shields.io/badge/license-MIT-lightgrey) ![Release](https://img.shields.io/badge/release-GitHub%20Releases-informational)

## Overview

Phone notifications arrive in a constant stream, and the few that matter (a message waiting on an answer, a bill due today) get buried under promotions and group chatter. Acting on them means hopping between WhatsApp, the calendar, a to-do list and a budget app.

Jarvis sits on top of all of them. It ranks incoming notifications by urgency and whether they need action, and you can talk to it at any time ("remind me at six to call Mum back", "what is on my calendar tomorrow", "reply that I'll be late"). Anything risky, such as sending a message or logging money, waits for your confirmation first.

## Key features

**Notification inbox**
- Ranks notifications from the apps you choose as urgent, today, later or noise, with a one-line summary and a suggested next step.
- Flags what actually needs action and lets you snooze, complete or dismiss items.
- Raises a heads-up for urgent items.

**Talk to it, in English or Arabic**
- Push-to-talk from the assistant gesture (when set as your default assistant), a Quick Settings tile, a home-screen widget or an app shortcut.
- Understands English and eight Arabic dialects, replies in the language you spoke, and reads replies aloud.
- Works from the lock screen once the phone is unlocked.

**Gets things done**
- Calendar: look up, create, change and delete events on the phone's own calendar.
- Reminders: exact-time reminders with snooze that survive a reboot.
- ToDo and BudgetSync (optional companion apps): add and complete tasks, check the budget, log an expense.
- WhatsApp: reply in an existing chat from its notification, or open a new chat with your message filled in.
- Briefings: ask "what is going on" for a summary of the inbox, today's calendar, tasks and reminders.

**Safe by design**
- Sending a message, logging money or deleting an event always needs your confirmation, enforced in code rather than left to the model.
- Built-in memory for lasting facts and preferences, which you can view and edit.
- Running API cost estimates in Settings.

**Automatic updates**
- Checks GitHub Releases once a day (or on demand in Settings, Updates), shows what is new, downloads the APK, verifies it is signed with the same key as the installed app, and installs it through the system installer. Can be turned off, and a version can be skipped.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/welcome.png" alt="First launch" width="200"><br><sub>First launch</sub></td>
    <td align="center"><img src="docs/screenshots/settings.png" alt="Bring your own Claude key" width="200"><br><sub>Bring your own Claude key</sub></td>
    <td align="center"><img src="docs/screenshots/updates.png" alt="Built-in updates" width="200"><br><sub>Built-in updates</sub></td>
  </tr>
</table>

## Download and install

1. Download the latest APK from the [latest release](../../releases/latest).
2. On your phone, allow installing apps from your browser or file manager when prompted (sideloading).
3. Open the APK and install it.

Requires Android 8.0 (API 26) or newer, and your own Claude API key.

## Getting started

1. Create an API key at [console.anthropic.com](https://console.anthropic.com).
2. Open Jarvis, go to Settings and paste the key under "Claude API key". Jarvis is bring-your-own-key: there is no built-in key and no Jarvis account.
3. Optionally enter what Jarvis should call you.
4. Work through the Setup list: microphone, calendar, contacts and notification permissions, notification access, and (optionally) set Jarvis as the default digital assistant.
5. Choose which apps' notifications Jarvis should watch, and your language (English, or Arabic with your dialect).
6. Optionally add the Jarvis tile to Quick Settings and the widget to your home screen.
7. Say or type a request, for example "remind me in 20 minutes to check the oven".

## Privacy and permissions

Jarvis has no server and no analytics. Your Claude API key is stored encrypted on the device using the Android Keystore. Requests go directly from your phone to Anthropic's API, using your key and billed to your Anthropic account.

What is sent to Anthropic: your spoken or typed requests and the conversation so far; the content of notifications from the apps you selected (title and text, for ranking); the results of tools Jarvis runs for you (for example calendar events, tasks or budget figures it looks up); a short context of today's calendar and open tasks used for ranking; and the facts saved in Jarvis's memory. Use the app selection in Settings to limit which notifications are processed. Anthropic's own terms and privacy policy apply to data you send to the API.

Update checks contact api.github.com (and GitHub's download hosts when you update). They send no personal data, only a request for the latest release of this repository.

What stays on the device: your API key, the notification inbox (kept for seven days), reminders, memory, settings and usage figures. Speech recognition and text-to-speech use the phone's own services.

| Permission | Why it is needed |
|---|---|
| Internet | Send requests to Anthropic's API. |
| Microphone | Speech recognition for voice requests. |
| Notifications | Show reminders and urgent heads-ups. |
| Notification access | Read notifications from the apps you choose, rank them, and use WhatsApp's reply action. |
| Calendar (read and write) | Look up, create, change and delete events. |
| Contacts (read) | Find a contact by name when starting a new WhatsApp message. |
| Exact alarms | Fire reminders at the exact time. |
| Run at boot | Reschedule reminders after a restart. |
| Install unknown apps (REQUEST_INSTALL_PACKAGES) | Install updates you approve from GitHub Releases. Android asks you to allow it the first time. |
| ToDo and BudgetSync assistant access | Signature-level permissions that let Jarvis talk to those apps (see below). |

## Works great with

- **ToDo**: list, add and complete tasks by voice.
- **BudgetSync**: ask for your month summary and recent entries, and log expenses after you confirm.

These integrations are optional. If an app is not installed, Jarvis keeps working and simply tells you that app is not available when you ask for it; Settings shows each app as Connected or not. The companion apps expose their assistant API behind signature-level permissions, so Jarvis, ToDo and BudgetSync must be signed with the same key. Install all three from the same release for this to work.

## Roadmap

- Proactive morning and evening briefings.
- Per-contact priority rules for notification ranking.
- Support for more messaging apps for replies.
- Optional on-device wake word.
- Tool integrations for more of the companion apps.
- Exportable conversation and cost history.

## Build from source

Prerequisites: JDK 17, the Android SDK with platform 35, and a phone or emulator running Android 8.0+.

```bash
git clone <this repository>
cd Jarvis
# Windows: gradlew.bat :app:assembleRelease      macOS / Linux:
./gradlew :app:assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`. Create a git-ignored `local.properties` with `sdk.dir=<path to your Android SDK>` if Gradle cannot find it.

Release signing uses the environment variables (or Gradle properties) `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`. If they are not all set, the release build is signed with the debug key, so anyone can still build it. Use the same signing key for Jarvis, ToDo and BudgetSync to enable the integrations.

Run the unit tests with `./gradlew :app:testDebugUnitTest`.

## Tech stack

Kotlin, Jetpack Compose (Material 3), Room, WorkManager, the Anthropic Java SDK (Claude Sonnet 5.5 or Opus 5.5 for the assistant, Claude Haiku 5.5 for notification ranking), Android NotificationListenerService, SpeechRecognizer and TextToSpeech.

## Support

Found a bug or have an idea? Open a GitHub issue.

## License

MIT. See [LICENSE](LICENSE).
