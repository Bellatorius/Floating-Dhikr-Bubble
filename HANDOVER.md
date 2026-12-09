# Handover: Floating Dhikr Bubble

Read this first if you are picking up this project, whether you are a person or an AI agent.

## What it is

An Android app (Kotlin, plain Views, no Compose) that shows a floating bubble over other
apps. Tapping the bubble counts dhikr. It can count up, count down from a number, or run a
**routine**: several dhikr counted down one after another, e.g. سبحان الله 33 · الحمد لله 33 ·
الله أكبر 34. Statistics screens were removed at the owner's request (taps are still saved).
The UI is in English and Arabic (RTL).

- Repo (public): https://github.com/Bellatorius/Floating-Dhikr-Bubble
- Releases with the APK: https://github.com/Bellatorius/Floating-Dhikr-Bubble/releases/latest
- Owner's GitHub account: `Bellatorius`

## The development environment

- Windows 11, project folder `Bubble counter` on the owner's H: drive.
- At first there was **no JDK or Android SDK** on this machine, and every build ran in GitHub
  Actions. `tools/setup-emulator.ps1` installs a private JDK 17, Android SDK, Gradle 8.11.1 and
  an emulator named `DhikrTest` under `%LOCALAPPDATA%\Android`. If `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`
  exists, it has been run, and you can build and test locally with `tools/run-emulator.ps1`
  (add `-Latest` to install the newest GitHub release, `-Screenshot x.png` to capture the screen).
- Tools present: `git`, `gh` (logged in as `Bellatorius`, with `repo` and `workflow` scopes),
  Python 3.13 (with the `cryptography` package, used once to make the signing key).
- Git identity is set **in this repo only**: the owner's name plus their GitHub
  `noreply` address, so their private email never lands in the public history.
- The owner tests on their phone with the APK from Releases. The emulator lets an agent
  install the APK and check the screens with `adb` and screenshots before the owner does.

## Rules from the owner

- **No AI attribution.** Do not add co-author trailers or "generated with" lines naming an
  AI tool to commits, PRs or files. Commits and contributors show only the owner.
- Keep the repo public.
- Do not offer the word "الله" (or the ligature ﷲ, which phones draw as the word) as a
  bubble *symbol*. Dhikr *names* that contain it, like سبحان الله, are fine.

## Build and release

`.github/workflows/build.yml` runs on every push to `main`, on pull requests, and by hand:

1. JDK 17 (Temurin), Gradle 8.11.1 via `gradle/actions/setup-gradle`. There is **no Gradle
   wrapper** in the repo; the workflow installs Gradle itself.
2. `gradle assembleRelease`
3. Copies the APK to `FloatingDhikrBubble-v1.0.<run_number>.apk`, uploads it as an artifact,
   and (not for PRs) publishes a GitHub Release tagged `v1.0.<run_number>`.

`versionCode` is the CI run number, so every build installs over the previous one.

Signing: `app/signing.p12` (PKCS12, alias `androiddebugkey`, password `android`) is committed
**on purpose**. It is a throwaway key so that every CI build has the same signature and
updates install over old versions without losing data. It is not secret and must not be
used for a Play Store release.

To check a build after pushing:

```powershell
gh run list --limit 3
gh run watch <run-id> --exit-status
gh run view <run-id> --log-failed
```

Versions: AGP 8.7.3, Kotlin 2.0.21, compileSdk/targetSdk 35, minSdk 26 (Android 8.0).
Dependencies: androidx core-ktx, appcompat, material, firebase-messaging, zxing core, CameraX (camera2, lifecycle, view). Lint does not fail the build.

## Code map

`app/src/main/java/com/dhikr/bubble/`

| File | What it does |
|---|---|
| `data/Db.kt` | SQLite (no Room). Tables `dhikr`, `session`, `click` (one row per tap), `routine`. Data classes `Dhikr`, `Session`, `Step`, `Routine`. Schema version 6; `onUpgrade` migrates from every older version. |
| `BubbleService.kt` | Foreground service (`specialUse`) that owns the overlay window. Touch handling (tap, hold, drag, drop on ✕), countdown and routine steps, vibration, notification with Undo/End. |
| `BubbleView.kt` | Draws the bubble: name (wrapped to fill the circle), count, nothing, or a symbol; progress ring; count-down number for the last N; "next dhikr" announcement; ✓ when done. |
| `BubbleState.kt` | `BubbleState`: in-memory state of the running session that the screens listen to. `Prefs`: settings and the running routine (saved so it survives a service restart). |
| `BaseActivity.kt` | Shared screen code: permission flow, start dialogs (count up/down), bubble editor, routine editor, settings dialogs, crash report dialog, `fitScreen()` (edge-to-edge insets and 720dp max width). |
| `MainActivity.kt` | List of bubbles and routines (tap = edit, long-press = delete), the running-session card, the menu. |
| `data/Adhkar.kt` | Built-in adhkar (text + usual count) and routines. They are added on first launch, and for existing users in the v6 migration, matched by name. |
| `Reminders.kt` | Random reminders: schedules an exact alarm at a random time inside the active hours; `ReminderReceiver` pops a count-down bubble (1 or 3 times) and schedules the next one. If a reminder bubble is already up, the new dhikr is stacked onto it (`BubbleService.stack`); if another session runs, it waits in `Prefs.pendingReminders` and pops when that session ends. Rescheduled on boot and app update. |
| `Haptics.kt` | Vibration (ALARM usage), shared by both bubble services. |
| `poke/Api.kt` | HTTP client for the poke server (`BuildConfig.POKE_SERVER`), `Account` (token + own name/code on the phone), `Person` (with `prettyCode`), `Poke`, `Api.parseCode`. |
| `poke/Pokes.kt` | Receiving pokes (dedup by id, history, inbox sync on app open), Firebase set up at run time from the server's `/config` (no google-services.json), `DhikrMessagingService`. |
| `poke/PokeService.kt` | Second foreground service: the poke bubble (🫵 badge, pink). Sits under the main bubble if one runs. Tap counts down, hold shows the sender, drag to ✕ dismisses. Queue saved in prefs. Finished pokes are saved as a normal session. |
| `poke/PokeActivity.kt` | First open asks for a name and registers. Shows your friend code and its QR (zxing), share/copy, rename. Add a friend by typing a code or with **Scan QR**. Also opened by friend links (`/f/CODE`, an Android App Link verified by the server's `/.well-known/assetlinks.json`), then offers to add that friend. People list (poke, block, remove), received pokes, delete code. |
| `poke/ScanActivity.kt` | The app's own QR scanner: CameraX preview + zxing on the Y plane (also reads light-on-dark codes). Asks for the camera only when used. Replaced Google's code scanner, which needs a Play-services download and failed on the emulator. |
| `Decor.kt` | `PatternView` (header star pattern) and `RingView` (gold progress ring with the count). |
| `DhikrApp.kt` | Application class: stores uncaught crashes (shown on next launch), app language helpers. |

Resources: `res/values/strings.xml` (English) and `res/values-ar/strings.xml` (Arabic) must
have the same keys. The in-app language uses AppCompat per-app locales; the service applies
it to itself on Android 12 and older (`withAppLocale()`).

## Design ("Calm emerald")

Screenshots of every screen are in `docs/screenshots/` and shown in the README.


Chosen by the owner from three mockups. Emerald header with a faint eight-pointed-star
pattern (`PatternView` in `Decor.kt`) that reaches under the status bar; cards overlap its
bottom edge. Soft gold accent (FAB, progress ring `RingView`, chips), warm cream background.
All colours are in `values/colors.xml` with dark versions in `values-night/colors.xml`; one
theme (`values/themes.xml`) covers both. Main screen: Hijri (Umm al-Qura) date in the header,
the running session as a card with a gold ring and routine progress, a **Poke friends card**
(replaces the toolbar hand), routines as a sideways row of alternating emerald/gold cards,
bubbles as white cards with a round play button. `fitScreen(root, content, header)` gives the
header the status-bar inset and keeps the status bar icons light on it.

## How counting works

- Starting a bubble asks: **Count down** from N (default: the bubble's target, else 33) or
  **Count up**.
- A routine is a list of `Step(dhikrId, count)`. The service runs one DB `session` per step,
  so each dhikr's statistics stay correct. When a step reaches 0, the service ends that
  session, starts the next one, shows the next name on the bubble for about 2 seconds, and
  vibrates. After the last step, the bubble shows ✓ and closes.
- While counting down, the bubble shows its usual face (name, symbol or nothing) until only
  `Prefs.reveal` taps are left (default 6, set in the menu). Then it shows the remaining number.
- A reminder bubble shows the dhikr's name for 3.5 s, then the number left. It never closes
  by itself (owner's request). Reminders that fire while it is up are appended as more steps;
  a badge shows how many dhikr are still waiting.
  Exact alarms (`USE_EXACT_ALARM`) are what allow the service to start from the background.
- Vibration uses the ALARM usage on purpose: Android drops touch-type vibrations from apps
  that aren't on screen.

## Accounts and pokes (server)

`server/` is a Cloudflare Worker with a D1 database; see `server/README.md`. The app reads
the server address at build time from `POKE_SERVER` (env, CI repository variable) or
`pokeServer` in `gradle.properties`. Empty = the Poke screen says pokes aren't set up.
Pushes use Firebase Cloud Messaging, but the service-account key lives only in the Worker
secret `FCM_SERVICE_ACCOUNT`, never in the repo (`FIREBASE_API_KEY` is a Worker secret too).
There is no login: the owner asked for a name-only friend code instead of phone + password.
Live: https://dhikr-poke.dhikr-poke.workers.dev

To test locally: `npm run dev` in `server/`, build with `POKE_SERVER=http://10.0.2.2:8787`.

## Open issues and unverified behaviour

- The owner reported that holding the bubble about 4 seconds "takes me to the app". No code
  path that opens the app was found. Touch handling was hardened and a crash recorder was added.
  If it happens again, ask for the text from the "Something went wrong" dialog and the
  phone model.
- Random reminders depend on Android letting an exact alarm start the bubble from the
  background. Some phone makers (Xiaomi, Huawei, some Samsung modes) kill background apps
  and may need battery optimisation turned off for the app.
- None of these have been checked on a real device by the developer: the vibration fix,
  long-name wrapping, Arabic layout, routines, countdown, and the layout on tablets and in
  landscape. They compile in CI, and the owner tests them.
