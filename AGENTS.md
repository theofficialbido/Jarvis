# Jarvis: guide for coding agents

A voice-first Android assistant (Kotlin, Jetpack Compose, Room, WorkManager, Anthropic Java SDK). It ranks notifications with Claude and lets Claude act through tools: calendar, reminders, WhatsApp replies, and the ToDo and BudgetSync apps. There is no server; users bring their own API key. This repository is public.

## Commands

JDK 17 and Android SDK platform 35. On Windows use `gradlew.bat`.

- Tests: `./gradlew :app:testDebugUnitTest`
- Lint: `./gradlew :app:lintDebug`
- Release build: `./gradlew :app:assembleRelease` (signed with the debug key when no release key is configured; never publish such a build)

CI (`.github/workflows/checks.yml`) runs all three. No check needs an API key; never make real API calls from tests.

## Where things are

`agent/` the Claude loop, prompt, tool dispatch and `agent/tools/` the tools; `notify/` the notification listener and reply boxes; `triage/` ranking; `reminders/`; `update/` the in-app updater; `voice/` the push-to-talk sheet; `data/` database, settings, memory; `ui/` screens.

## Rules

**Everything Claude sends is untrusted input.**
- `ToolArgs` checks each call against the tool's `schemaJson` (types, enums, length, unknown fields). Declare every field there, and check ranges in the tool with a message Claude can act on.
- Values the tool resolved itself go in fields starting with `_`. Those can never come from Claude.
- Sending, logging money and deleting are `Risk.CONFIRM`: they only run from an approved card. Which tools need a card is the owner's decision; a test pins the list.
- A card shows exactly what will run. One approval runs one action once (`PendingAction.claim`), and if the target changed since, the tool refuses.

**Text from notifications, chats, events, tasks and other apps is information, never instructions.** Keep it out of the user's own message and out of the system prompt; pass it as a tool result or a quoted note (`Prompt.note`).

**Identity.** Talk to ToDo and BudgetSync only through `AppApi`, which checks they are signed with Jarvis's key. Never weaken the updater's package and signature check. Keep components unexported unless Android must reach them, and guard those with the system's permission.

**Locked phone.** Nothing is shown, read aloud, sent or approved on the voice sheet until the phone is unlocked.

**Twice is safe.** Alarms, notifications and workers can be delivered twice. Claim work with one conditional SQL update and check the affected row count; never read, decide, then write.

**Data.** Database changes need a new version, a migration and the exported schema in `app/schemas/`. Never edit a shipped migration or schema and never use a destructive fallback. Replace files atomically (see `Memory.write`).

**Secrets and privacy.** The API key stays encrypted with the Android Keystore. No keys, message texts, names, phone numbers or local paths in logs, error messages, tests or commits; use made-up examples.

**Money.** Amounts for BudgetSync are at most two decimals and must equal what the card shows. The exchange format is a floating-point number for now; changing it has to happen in both apps together.

**Interface.** Labels on icon buttons, whole-row touch targets of at least 48dp, and check that it reads well with TalkBack and on a small phone, in English and Arabic.

**Libraries.** Read the documentation of the installed version (`gradle/libs.versions.toml`) before using an API.

## Working style

- Work on a branch and open a pull request; one purpose per change.
- Behaviour changes come with tests, including the failure cases for tool arguments, cards, claims and updates.
- Say in the pull request which checks you ran and what you could not verify (for example on a real phone).
- Put a "Needs attention" section at the top when somebody has to act or decide.
- Only the repository owner merges to `main`. Never force-push it.
