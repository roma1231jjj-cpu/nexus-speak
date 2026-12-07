# Nexus Speak

[![Release](https://img.shields.io/github/v/release/roma1231jjj-cpu/nexus-speak?label=release)](https://github.com/roma1231jjj-cpu/nexus-speak/releases/latest)
[![Android](https://img.shields.io/badge/Android-13%2B-3DDC84)](https://github.com/roma1231jjj-cpu/nexus-speak/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-8B5CF6)](LICENSE)
[![Language](https://img.shields.io/badge/UI-RU%20%2F%20EN-2563EB)](#languages)

A voice assistant for Android that talks to **your own** AI provider. Say the wake word «Нэксус» and talk: it answers out loud, keeps the conversation and controls the phone. Wake word, on-screen chat, phone control, screen reading, notification reading, dark and light themes, Russian and English UI. No built-in key, no bundled provider — the app is code only.

> Part of the **Nexus × АутSquad** family (АутSquad is us — the owner and the AI that builds these apps).

**Русская версия:** [README.md](README.md) · **Screenshots:** [docs/](docs)

| Dark (EN) | Light (EN) | Main screen (EN) |
|---|---|---|
| <img src="docs/en-settings-dark.png" width="240" alt="Dark theme" /> | <img src="docs/en-settings-light.png" width="240" alt="Light theme" /> | <img src="docs/en-main-dark.png" width="240" alt="Main screen" /> |

Screenshots are generated from the real interface by `./gradlew app:shots`.

## Table of contents

- [Install](#install)
- [Keys and privacy](#keys-and-privacy)
- [Update integrity](#update-integrity)
- [Settings backup](#settings-backup)
- [Supported providers](#supported-providers-openai-compatible)
- [How to call it](#how-to-call-it)
- [Features](#features)
- [Languages](#languages)
- [Themes](#themes)
- [Build from source](#build-from-source)
- [Limitations (honest list)](#limitations-honest-list)
- [What's new](#whats-new)

## Install

1. Download **Nexus.apk** from [Releases](https://github.com/roma1231jjj-cpu/nexus-speak/releases/latest).
2. Allow installs from unknown sources and install the APK.
3. Android 13 or newer (`minSdk 33`). On Android 8–12 the APK will not install at all: the system refuses a build that requires API 33.
4. Open **Settings → “Choose provider”** → pick one from the list or type your own base URL → paste your API key.
5. Models and prices load automatically. Tap **“Make default assistant”**.

Updates are checked against `update.json` in this repository but are **never downloaded silently**: the version check only reports that a build exists, and the file is fetched after you press “Download”. Both the checksum and the signature are verified — see [Update integrity](#update-integrity).

## Keys and privacy

This build ships **no API key and no default provider** — only app code.
You enter the key yourself; it is encrypted with Android Keystore (AES-GCM) in the app's private preferences and is never written to a backup.
The app talks to the LLM provider you chose and to the TTS engine selected in Settings. Cloud TTS is on by default: answer text goes to the free Google Translate voice; the system voice works offline. Contacts, notifications and screenshots reach the model only after you enable «Private tools»; location needs a separate consent — the «Allow location» toggle in Settings (on top of Private tools and the location permission).

**Network**: this is a personal app that mostly talks to local LM Studio/Ollama on the home network. At the system level cleartext (non-HTTPS) traffic is allowed for the whole network, because Android cannot whitelist IP ranges like 192.168.* — but in code the app itself uses `http://` only for loopback and private IPv4 (10.x, 172.16–31.x, 192.168.x): a shared check (`Net.isPlainHttpAllowed`) guards the LLM client, cloud TTS and web page reading (`open_url`) alike. Everything else must be `https`, redirects included, re-validated on every hop; the network is trusted, HTTPS is not prohibited and is used wherever the provider serves it.

**Permissions**: besides the obvious ones (microphone, notifications, contacts, location) it needs — “Phone” (`READ_PHONE_STATE` + the call log `READ_CALL_LOG`: Android only delivers the caller's number when both are granted; without the log Nexus says “unknown number”), “Answer phone calls” for the auto-answerer, and “Modify audio settings” (`MODIFY_AUDIO_SETTINGS`): the app mutes system sounds while speaking, changes media volume on command and turns on the speakerphone for the auto-answerer.

## Update integrity

`update.json` in the repository root is the only update manifest:

```json
{
  "versionCode": 64,
  "versionName": "1.10.12",
  "apkUrl": "https://…/Nexus.apk",
  "sha256": "64 hex characters — SHA-256 of the APK",
  "notes": "what's new"
}
```

What the app does:

- the version check (silent check on opening settings, or the “Check for updates” button) **never starts a download**;
- the APK (about 11 MB today) is fetched only after an explicit “Download” tap;
- SHA-256 is computed while the file is written and compared with `sha256` from the manifest. On mismatch the file is deleted and the update is cancelled with an error. A missing or malformed `sha256` means no update is offered at all (“обновление без контрольной суммы не устанавливаю” — I don't install updates without a checksum);
- before installing, the SHA-256 of the APK signing certificate is compared with the signature of the installed app (`PackageManager.getPackageInfo(…, GET_SIGNING_CERTIFICATES)`). A foreign, re-signed or broken APK is refused;
- installation goes through a `PackageInstaller` session, the final confirmation is the system one.

Check it yourself:

```bash
sha256sum Nexus.apk                        # compare with "sha256" in update.json
apksigner verify --print-certs Nexus.apk   # which key signed the file
```

## Settings backup

The app keeps two copies of your settings:

- `files/settings-backup.json` — full settings and dialogue history, inside the app's private storage. It never contains API keys. Survives an update, disappears with the app;
- `Downloads/Nexus Speak/nexus-settings-backup.json` — stripped copy: **no API keys, tokens, sessions and no personal data** (`userInfo`, the auto-answer greeting and chat history are never written there). That file is safe to send or show.

Restore reads a file you pick: the system SAF dialog (`ACTION_OPEN_DOCUMENT`, `application/zip` or any file) returns a JSON or a ZIP containing the backup, read through `ContentResolver`, so the app needs no access to your whole Downloads folder. On first launch after reinstall the app also tries the private copy and then the public copy in `Downloads/Nexus Speak`. API keys are never restored and must be entered again.

## Supported providers (OpenAI-compatible)

Polza.ai · OpenRouter · OpenAI · DeepSeek · Groq · Mistral · Together AI · Google Gemini · local server (LM Studio / Ollama) · any custom base URL.

Just enter the URL — the app detects the provider, tries `/models` and `/v1/models`, downloads the model list with prices per million tokens and picks the chat model and the vision model for you.

## How to call it

| Way | What works |
|---|---|
| Say “**Nexus** …” | “Nexus, what time is it”, “Nexus, turn on the flashlight” |
| Assistant button / gesture | long press the power button or a navigation gesture |
| Headset button | if Nexus Speak is the default assistant |
| App icon | big screen with **Voice** and **Chat** modes |

Wake-word pronunciations understood: `нэксус`, `нексус`, `нэкси`, `некси`, `нэкс`, `некс`, `nexus`.

## Features

### Dialogue
- **Two modes**: 🎤 Voice (overlay above any app) and 💬 Chat (messenger-style history).
- **Streaming answers** — text appears as it is generated, speech starts per sentence.
- **Messenger bubbles**: yours on the right, Nexus on the left.
- **Multiple sessions**: history, auto-generated titles, switch and delete.
- **Voice setup**: pick an installed Russian voice, set rate and pitch, test the sound.
- **Memory about you**: a “What Nexus knows about you” block is injected into every request. The AI can maintain it itself: “remember that I hate phone calls”, “what do you remember about me?”, “forget about work”.
- **Personas**: 7 built-in characters (brief, friendly, secretary, engineer, translator, kids) plus your own prompts. The hidden system prompt is not editable and never shown.
- **Macros** — your own phrase-commands: open an app, open a link, flashlight, volume, timer, pause.
- **Pause and resume**: a Pause button, auto-pause after two empty turns, voice commands “pause”, “stop”, “start over”.
- **Conversation window**: how long to wait for a follow-up after an answer (immediately / 10 / 20 / 30 / 60 s).

### Phone control
- Open apps and links, search the web.
- Flashlight, volume, alarms and timers, calls and SMS, contacts.
- **Neither a call nor an SMS is ever sent silently**: Nexus opens the system dialer (`ACTION_DIAL`) or the messaging composer (`smsto:`) with the number and the ready text filled in — you confirm and send.
- Screen reading (screenshot → vision model): “what's on the screen?”.
- Weather, rates, news — through the built-in web tool.

### Autonomy
- **Wake word** on the system speech recognizer (Google Speech Services required; without them the app says so plainly).
- **Notification reading** aloud with quiet hours (23:00–08:00) and duplicate protection.
- **Who is calling** — announces the contact name. The caller's number arrives only with two permissions: `READ_PHONE_STATE` and the call log (`READ_CALL_LOG`) — they are requested together; without the log the announcement says “unknown number”.
- **Call auto-answer**: after N seconds it picks up, speaks a greeting and hangs up (Android does not let an app listen to call audio). The “saved contacts only” mode requires contacts access: without it the whitelist cannot work, and Settings says so plainly.
- Quick-settings tile: turn listening on and off with one tap.

### Models
- Model catalogue with prices in ₽ straight from the provider.
- Separate models: text, fallback, vision, vision-fallback — all through search and pick, no manual IDs.
- Daily spend tracking.

## Languages

Settings → **Language / Язык — Русский / English**. Switching is instant, scroll position is kept, no restart. Everything the user sees is translated: settings, main screen, assistant panel states, chat and history, dialogs, toasts, notification and tile. Dialogues and what you type are never translated. Speech recognition and voice commands follow the UI language.

## Themes

Three named themes next to the language switch:

| Theme | Palette |
|---|---|
| **Dark** | near-black #0B0C0E + amber #E8A33D |
| **Light** | warm off-white #F6F4EF + amber #9A650D |

Plus **AMOLED** — pure black on top of Dark. Colours live in theme attributes, so every screen, card, chat bubble, dialog, status bar and system widget icon changes together — no restart, no per-theme layouts.

## Build from source

The Gradle wrapper (`gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.jar`, Gradle 8.7) is committed, so you only need JDK 17+ and the Android SDK. Run `gradlew.bat assembleDebug` on Windows or `./gradlew assembleDebug` on Linux/macOS; the direct wrapper command below works too.

```bash
# debug build, signed with the debug key
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain assembleDebug

# release build, needs your own signing key (below)
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain assembleRelease

# or, with Gradle 8.7+ installed
gradle assembleRelease
```

Java only, no Compose. `minSdk 33`, `targetSdk 34`. The `-Plowapi` flag lowers `minSdk` to 28 for an old emulator and screenshots only — never for a release.

Repository layout: `app/` — the Android app (code in `app/src/main/java/com/local/aivoice`), `docs/` — screenshots and the audit log (`BUGS_AUDIT.md`), `update.json` — the auto-update manifest.

### Signed release

A release is signed only with your own key: signing a release with the debug key is forbidden, and without a key the build fails with “Нет ключа подписи” (no signing key).

```bash
keytool -genkeypair -v -keystore nexus-release.jks -alias nexus \
  -keyalg RSA -keysize 4096 -validity 10000
```

`keystore.properties` in the project root (listed in `.gitignore`, never committed):

```properties
storeFile=nexus-release.jks
storePassword=…
keyAlias=nexus
keyPassword=…
```

Environment variables work too: `NEXUS_KEYSTORE`, `NEXUS_KEYSTORE_PASSWORD`, `NEXUS_KEY_ALIAS`, `NEXUS_KEY_PASSWORD`. The APK lands in `app/build/outputs/apk/release/`.

The release build uses only your own key and stops with an error without one; it never falls back to the debug key. An update from `update.json` only installs over an app with the same signature, so build your fork with your own key.

## Limitations (honest list)

- Android does not expose call audio to apps — the “auto-answer” can only greet and hang up.
- The voice comes from the system TTS engine. If no Russian voice is installed, Nexus says so and offers to open the synthesis settings.
- Tokens are spent on every request, jokes and weather included.
- Edge neural voices respond 403 from Russia; the app remembers that for a day and uses the phone engine instead of wasting 12 seconds per phrase.

## What's new

**1.10.16 — audit 4: connection-level network, AI streaming, logs**
- SSRF/DNS-rebinding is closed at the connection level: http passes only when the connection's actual IP is local (loopback/private ranges), outbound is https only. The window between address validation and sending the key is closed: OkHttp re-resolves, but the connection passes the guard on every route. The same guard covers chat, model catalog, updates, WebTools and TTS.
- Background AI-stream callbacks no longer touch the UI or voice after the screen is gone (`isFinishing`/`isDestroyed`), while the conversation history is still kept in full — the saving contract is intact.
- The provider address is saved on focus change, Enter, and when the screen goes to background — flushed before the model catalog and “test connection”.
- classify no longer schedules a DNS task per call: the background resolve runs only for stale cache.
- `Log.write` is synchronized (one full line from any thread), rotation cuts the log at line boundaries; query strings are scrubbed from error texts in the log; non-fatal update errors go to `Log.debug` instead of crash.log.

**1.10.15 — audit 3: network, logs, signing**
- The provider address check answers on the main thread — `CalledFromWrongThreadException` is closed; `https` is verified without a DNS thread; “the name does not resolve” is now distinct from “address is for the local network only”, a DNS failure is cached for 10 seconds instead of 120; requests run on a shared executor instead of a thread per request.
- The address is validated as you type and on manual save — the error shows in the field instead of waiting for the first message. Cancelling the check no longer fires an LLM request, so tokens are not spent.
- Honest logs: `Log.debug` writes to `app.log` in release builds too; `crash.log` and “Последний краш” list only real crashes; non-fatal update errors are no longer marked as crashes.
- All networking runs on one shared `OkHttpClient`: the model catalog and chat share a single connection pool.
- The release-signing guard now covers `install*`/`publish*` — a build without the key fails immediately instead of reaching publication unsigned.
- i18n: 24 dead keys removed.

**1.10.14 — new logo**
- The v2-speak-3 logo is in: two speech bubbles with amber voice bars. The adaptive app icon is refreshed together with legacy icons in every density (mdpi–xxxhdpi), so the launcher shows the new mark — no stale cache.
- Added a monochrome themed icon (Android 13+), the logo in notifications and the quick settings tile, and a header mark on the main screen that follows the active theme colors.
**1.10.13 — local servers by hostname**
- Fixed the main audit bug: `http://lmstudio.local:1234/v1` and `http://mybox.lan:11434` no longer get rejected in chat. The pre-send address check no longer resolves DNS on the main thread: localhost and private IPs are instant, hostnames resolve in the background with a cache.
- Fixed the rejection copy (“сети , для интернета” stray space/comma); added the 16 missing English strings plus 5 on the settings screen; emoji/symbols replaced with icons/text markers; remaining glass (GlassCard) removed, PulseView deleted; CoreTest now covers Net (IP ranges, hostnames, rejection text).

**1.10.12 — design system v2**
- The UI moved to Nexus v2: background blobs, floating orbs, the spinning globe and the splash animation are gone; glass panels replaced with flat cards and hairline borders.
- Two themes now — **Dark** (near-black #0B0C0E, amber accent #E8A33D) and **Light** (warm off-white #F6F4EF, accent #9A650D). The old Midnight/Frost/Graphite palettes migrate automatically.
- 4–12 px radii, a chat loading skeleton, an honest empty state, pressed states; em dashes and emoji removed from UI strings. Functionality unchanged.

**1.10.11 — network and string-template re-audit**
- The app no longer talks plain `http` to the outside: one shared check (`Net.isPlainHttpAllowed`) guards the LLM client, cloud TTS and web page reading (`open_url`) — cleartext is allowed only for loopback and private IPv4 (10.x, 172.16–31.x, 192.168.x); the internet and redirects are `https`-only, re-validated on every hop (closes the prompt-injection channel through `open_url`). LAN servers (LM Studio / Ollama on the home network) keep working.
- Every remaining string concatenation became an i18n template (`L.s(fmt, args)`): English word order is correct everywhere — 49 new template keys, 56 obsolete fragments removed. The English UI is fully translated.
- The vision-model heuristic is narrowed (gemini only 1.5+/2.x, gpt-4-turbo added); “Macro → wait” is interrupted by “stop” instantly; Edge TTS is blocked only on an explicit server refusal (401/403/404), a timeout is not one.
- The top 10 dangerous silent errors (contacts, calls, backups, TTS) are logged in debug builds.
- Point-by-point audit: [docs/BUGS_AUDIT.md](docs/BUGS_AUDIT.md). Screenshots come from `./gradlew app:shots` (ShotTest is not part of the regular tests).

**1.10.10 — home network, calls, location consent**
- Local servers on the home network work: `network_security_config` allows cleartext (Android cannot whitelist IP ranges like 192.168.*); the network is trusted, HTTPS is not prohibited.
- Double utterances are gone (races in the speech queue); queued call announcements are spoken immediately, without a pause of up to 1.2 s.
- Call permissions come with explanations: the auto-answerer says plainly which permissions it needs and that the contact whitelist does not work without contacts; the caller's number arrives only together with `READ_CALL_LOG` (without the log — “unknown number”).
- Location reaches the model only after a separate consent — the “Allow location” toggle.
- Deleting sessions no longer touches the active one; “clear” with a phrase deletes only that one.

**1.10.5 — two-way language switching**
Language switching stopped being one-directional: EN→RU used to leave code-set strings in English because the source text was remembered already translated. Now any text is first reduced to the Russian original through a reverse dictionary and then translated to the current language — for layouts, code and `contentDescription` alike. Dialogues and your own messages are marked `L.keep()` and never translated. The “listen to Nexus” switch and dialog buttons are painted with theme colours (they were white on white), buttons are no longer all-caps, and the language switch is labelled Russian / English. Recognition and voice commands follow the UI language, with English “new chat”, “pause”, “be quiet” added. Splash is skippable by touch and capped at 2.6 s, the TTS check no longer freezes settings for three seconds, recognition timeout is released when the screen closes, and permissions are requested by button instead of all at once on start.

**1.10.4 — English on every screen**
The language switch no longer sticks: translation is applied on every screen rebuild, so late strings (answers, timings, statuses, popups) are translated too. On the light theme the background provider logos are dimmed — coloured blobs used to read as artifacts.

**1.10.3 — listens at once, livelier voice**
The voice panel no longer thinks for 2–3 seconds before starting: the recognizer is warmed at app start (`Warm`) and the synthesizer comes up after the microphone is already on. Wake-service stop wait is shorter (60 ms steps, 600 ms max). The default voice is the liveliest available: with Google Speech Services installed the app picks a network Russian voice (`ru-ru-x-ruc-network` and similar) instead of “compact”.

**1.10.2 — same look on every Android, English screenshots**
Theme glow and glass cards are no longer built from XML gradients with theme colours: those gradients are unsupported on some ROMs and the screen crashed on open (`Resources$NotFoundException: drawable/bg_blobs`). Glow is drawn by code (`NxBlobs`), the card is a solid theme layer with a light highlight on top. Same look, no crashes. Three English screenshots: settings in Midnight, settings in Frost, main screen in Graphite.

**1.10.1 — three themes, switch next to language**
A **Theme / Тема** block appeared right under the language switch. Palettes live in theme attributes (`nxBg`, `nxPrimary`, `nxTextMain` and so on) instead of screen code, so main screen, assistant panel, chat, settings, pickers, glass cards, bubbles and status bar all take colour from the theme. The choice is stored as `theme` and applied instantly via `recreate()` with scroll kept. Frost is light: dark status bar icons, blue accents, readable text. AMOLED stays on top of Midnight and turns itself off when Frost is chosen.

**1.10.0 — bilingual UI RU / EN**
A **Language / Язык — Русский / English** block in settings. Instant switching, settings scroll kept, no restart. Everything a human sees is translated: the whole settings screen (voice, models and API, persona, auto-answer, macros, updates), main screen, assistant panel states (“Listening…”, “Thinking…”, “Speaking…”), chat and history, pickers, toasts, shade notification and quick-settings tile. Translations live in `assets/i18n_en.json` and are picked up at screen open, so new strings need no layout edits. Default language comes from the system: Russian phone → Russian UI, anything else → English. Technology and provider names (OpenAI, Edge, ElevenLabs, Gemini, DeepSeek, SpeechKit) are never translated.

Older releases (1.9.x and before) are described in the Russian [README.md](README.md) and on the [releases page](https://github.com/roma1231jjj-cpu/nexus-speak/releases).
