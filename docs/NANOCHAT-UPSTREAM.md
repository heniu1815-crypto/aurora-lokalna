# NanoChat

[![Android build](https://github.com/CesarPetrescu/NanoChat/actions/workflows/android.yml/badge.svg)](https://github.com/CesarPetrescu/NanoChat/actions/workflows/android.yml)

An Android assistant that runs Gemini Nano entirely on the phone through [ML Kit's Prompt API](https://developers.google.com/ml-kit/genai/prompt/android) and AICore. Replies stream locally and work offline. It saves conversations, works through multi-step tasks, reads and edits Markdown, and generates PDFs in a private workspace. The model can also propose phone actions (timers, alarms, calendar events, search, maps, calls, texts, email, links, sharing), each shown as a card you confirm before it runs.

<p>
  <img src="docs/screenshots/chat-light.png" width="24%" alt="Chat with action cards, light theme">
  <img src="docs/screenshots/chat-dark.png" width="24%" alt="Chat with action cards, dark theme">
  <img src="docs/screenshots/history.png" width="24%" alt="Saved conversations">
  <img src="docs/screenshots/workspace.png" width="24%" alt="Markdown and PDF workspace">
</p>

## Requirements

- A phone on Google's [Prompt API device list](https://developers.google.com/ml-kit/genai#prompt-api-device-support). Android version alone does not guarantee compatibility; available Full/Fast models depend on the device and AICore. Unsupported phones show an unavailable screen.
- Locked bootloader. AICore doesn't run on unlocked devices.
- Android 8.0 (API 26) or newer.

## Install

### Get an APK

1. Open [Actions → Android](https://github.com/CesarPetrescu/NanoChat/actions/workflows/android.yml).
2. Select the latest successful **main** build, then download **apk** under **Artifacts** (GitHub sign-in required).
3. Extract the downloaded ZIP and open `NanoChat-<commit>.apk` on your phone. Allow your browser or file manager to install unknown apps when Android asks.
4. For tagged versions, use the APK attached to [Releases](https://github.com/CesarPetrescu/NanoChat/releases), without downloading an artifact ZIP. Releases appear only after a version tag is pushed and its build succeeds.

With USB debugging enabled, you can instead run:

```sh
adb install -r NanoChat-*.apk
```

Main and tagged builds use the same repository signing key when configured. Pull-request builds use a temporary debug key and are intended for testing; they may require uninstalling another build first.

### First launch and everyday use

1. Connect to Wi-Fi and open NanoChat. AICore checks availability and downloads the model if needed. Keep the phone charged; the setup screen shows download conditions and **Check now**, **Update AICore**, and settings buttons.
2. Wait for **Running on this phone**, then type a message or tap a suggestion. No API key or server configuration is needed.
3. Use the **Full/Fast** menu to change the model. Each has its own availability; the conversation carries over.
4. Try “Set a 10 minute timer for tea” or “Add dentist tomorrow at 10:00 to my calendar”. Review the proposed action card, then confirm or dismiss it. Calls open the dialer; messages and email open drafts for you to send.
5. Use **Stop** to pause work, **More → Continue task** to resume, or **New chat** to start another saved conversation. Type while it works to queue a steering message for the next turn.

After model setup, text generation runs locally and can work offline. Search, maps, links, and other external apps may need internet access. Conversations and documents are saved locally in app-private storage. They survive process termination and app updates signed with the same key. Uninstalling the app or clearing app data removes them; export important documents first.

### Troubleshooting

| Problem | What to try |
| --- | --- |
| Model unavailable | Check Google's Prompt API support list, update Android/AICore, and tap **Check now**. Installing the APK does not add device support. |
| Download stays pending | Use unmetered Wi-Fi, charge the phone, check free storage, and update AICore. AICore may not expose progress. |
| Reply stops or quota error | Keep NanoChat in the foreground. Wait before retrying quota errors; shorten large messages. |
| Action cannot open | Install an app that handles that action, such as a calendar or maps app. |
| APK update rejected | Check whether the installed APK came from a debug/PR build with a different signing key. Uninstall that build before switching. |

## Your assistant workspace

Open **Workspace → Import file** to copy a UTF-8 `.md` or `.txt` document selected with Android's file picker. The app receives only that file; it does not request broad phone-storage access. You can also create or edit Markdown directly in Workspace.

Try these tasks:

- “Read notes.md and write a concise summary in summary.md.”
- “Create a three-day packing checklist in packing.md, then generate packing.pdf.”
- “Read plan.md, replace the Monday section with this schedule, then make plan-v2.pdf.”

The assistant runs a loop: generate a tool request, execute it, save its result, and request the next turn. Workspace reads, new files, exact edits, appends, and PDF creation run automatically. Each result appears in the conversation. Phone actions pause for your confirmation before the loop continues.

Files are shared across conversations. **Edit/Open**, **Save a copy**, and **Share** are available beside each file. Generated PDFs use native Android rendering with wrapped text, simple Markdown headings/bullets, page numbers, and multiple pages. Advanced Markdown layout, images, and reading existing PDFs are not supported.

### Saved conversations and context

- **History** lists saved conversations. Open, rename, or delete them; deleting a chat does not delete workspace files.
- **Branch from here** creates a separate saved conversation from an earlier message, preserving the original. Branching does not undo file edits or re-run previous phone actions.
- Older messages are summarized automatically when the next request would exceed the model's context budget. **More → Compact context** does this manually. **View memory summary** lets you inspect the summary. The complete transcript remains saved and visible.
- Steering messages submitted during work enter the next turn after the current tool result. Queued messages are saved, including when you stop or close the app.
- Runs pause after 12 assistant turns. Review results and tap **Continue task** to give it another 12 turns. Stop prevents further turns; a file write already underway finishes and records its result.
- After a crash/process restart, interrupted work is marked and requires an explicit Continue. The app never automatically replays a pending phone action on restart.

This native Kotlin implementation follows the session/tool-loop/compaction concepts described in [Pi's agent loop](https://pi.dev/docs/latest/how-pi-works) and [compaction reference](https://pi.dev/docs/latest/compaction). It does not embed Pi's TypeScript runtime or expose a shell.

## Features

- **Full and Fast models.** Pick from the menu at the top. Each variant has its own availability and download; the chat carries over when you switch.
- **Persistent conversations and agent turns** with history, branching, compaction, steering, stop, and continue. Light Markdown (bold, bullets, headings) is rendered.
- **Actions with confirmation.** Nothing runs until you tap the button on the card. Timers and alarms are set directly; the rest open the right app pre-filled. The dialer never places a call on its own.
- **Foldable-aware layout.** Content is capped at a readable column width on the unfolded screen, and state survives fold/unfold.
- **Accessibility support.** Light/dark themes, scalable type, TalkBack labels, headings, and status announcements. Screenshot tests cover chat, download, and unfolded layouts; they are not a substitute for testing accessibility on a phone.

## Build

Use **JDK 21** (the CI version), Android SDK Platform 37, and the included Gradle wrapper. Initial builds need internet access to download dependencies and SDK tools.

```sh
git clone https://github.com/CesarPetrescu/NanoChat.git
cd NanoChat
# Set ANDROID_HOME to your SDK, or set sdk.dir in local.properties.
sdkmanager "platforms;android-37.0"
./gradlew --no-daemon --max-workers=2 testDebugUnitTest lintDebug assembleRelease
```

On Windows use `gradlew.bat`. Android Studio can open the repository root and manage the SDK for you. Accept SDK licenses with `sdkmanager --licenses` if prompted.

Outputs:

- Installable APK: `app/build/outputs/apk/release/app-release.apk`
- Unit-test report: `app/build/reports/tests/testDebugUnitTest/index.html`
- Lint report: `app/build/reports/lint-results-debug.html`
- Recorded UI screenshots: `app/build/shots/`

Without signing variables, local release builds use the local debug key. The parser, persistence, agent-loop, compaction, and UI tests run on Robolectric. Native PDF tests run on an Android emulator in CI; with an emulator/device connected, run `./gradlew connectedDebugAndroidTest`. They do **not** exercise real Gemini Nano inference; that needs a supported physical phone.

## Releases and signing

CI (`.github/workflows/android.yml`) runs tests, lint, and an APK build for pushes to `main`, pull requests, and manual runs. It uploads APKs (30-day retention), screenshots, and diagnostic reports as artifacts. Pushing a tag `vX.Y` publishes a signed GitHub Release only after both the build and native device tests pass.

The repository uses four GitHub Actions secrets for stable signing. For a fresh fork, perform this one-time setup, replacing `YOUR_GITHUB_USER` with the fork owner (do not replace an existing release key):

```sh
keytool -genkeypair -v -keystore nanochat-release.jks -alias nanochat \
  -keyalg RSA -keysize 4096 -validity 10000

gh secret set --repo YOUR_GITHUB_USER/NanoChat NANOCHAT_KEYSTORE_B64 < <(base64 -w0 nanochat-release.jks)
gh secret set --repo YOUR_GITHUB_USER/NanoChat NANOCHAT_KEYSTORE_PASSWORD   # the password you chose
gh secret set --repo YOUR_GITHUB_USER/NanoChat NANOCHAT_KEY_PASSWORD        # same password (PKCS12 keystores use one)
gh secret set --repo YOUR_GITHUB_USER/NanoChat NANOCHAT_KEY_ALIAS --body nanochat
```

Run key generation outside your checkout. Keep `nanochat-release.jks` and its passwords backed up securely outside the repo. Every future update must be signed with it, or users have to uninstall first.

To release: bump `versionCode` and `versionName` in `app/build.gradle.kts`, commit, then `git tag v1.3 && git push origin v1.3`. CI refuses tags that don't match `versionName` and refuses to release without the signing secrets.

## How it works

- **Model access.** `Generation.getClient(...)` with a Full or Fast model preference. The app polls `checkStatus()` while AICore downloads, because the `download()` flow doesn't always report progress.
- **Conversation.** The Prompt API is stateless. Each request contains a rolling summary and recent role-labelled messages/tool results. Token counts reserve room for output; older context is summarized without deleting saved messages. If even a safe summary cannot fit, work pauses instead of silently discarding context.
- **Actions.** The beta Prompt API has no tool-calling field on requests, so the system instruction asks the model to emit `<action>{json}</action>`. `Actions.kt` treats that output as untrusted: every field is validated (http/https links only, phone and email formats, time ranges, length caps), anything malformed is dropped, and the tag is hidden from the chat while it streams.
- **Design tokens.** `ui/Theme.kt` defines every Material 3 color role plus semantic extras, an IBM Plex Sans type scale, and spacing and shape tokens. `ScreensTest` renders the empty, chat, and downloading screens in both themes so visual changes show up in review.

## Limitations

- Small on-device model: good for short tasks, weaker on facts. It sometimes answers in text instead of proposing an action; rephrasing usually helps.
- AICore enforces foreground-only inference and per-app quotas. Leaving the app mid-reply stops it.
- Markdown/text documents are limited to 128 KiB each; reads are paged. Files use plain filenames, without subdirectories. New-file tools refuse to overwrite existing files; edits require an exact unique text match.
- Compaction summaries can omit details. Inspect the memory summary and restate critical constraints when needed.
- Autonomous work runs while the app is in the foreground. Background inference restrictions and model quotas can pause a run. This is not an always-on background service.
- It can't read contacts, so calls, texts and email need the number or address in the message.

## Licenses

- Code: [Apache License 2.0](LICENSE).
- IBM Plex Sans: [SIL Open Font License 1.1](licenses/IBM-Plex-OFL-1.1.txt).
- Icons: [Material Symbols](https://github.com/google/material-design-icons), Apache License 2.0.
- Gemini Nano via ML Kit is subject to the [ML Kit GenAI API terms](https://developers.google.com/ml-kit/genai-terms).
