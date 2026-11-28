# Handover: Floating Dhikr Bubble

Read this first if you are picking up this project, whether you are a person or an AI agent.

## What it is

An Android app (Kotlin, plain Views, no Compose) that shows a floating bubble over other
apps. Tapping the bubble counts dhikr. It can count up, count down from a number, or run a
**routine**: several dhikr counted down one after another, e.g. سبحان الله 33 · الحمد لله 33 ·
الله أكبر 34. The app keeps per-bubble statistics (days, weeks, months, streaks, sessions).
The UI is in English and Arabic (RTL).

- Repo (public): https://github.com/Bellatorius/Floating-Dhikr-Bubble
- Releases with the APK: https://github.com/Bellatorius/Floating-Dhikr-Bubble/releases/latest
- Owner's GitHub account: `Bellatorius`

## The development environment

- Windows 11, project folder `H:\Claude Projects\Bubble counter`.
- **There is no JDK or Android SDK on this machine.** Nothing is compiled locally. Every build
  runs in GitHub Actions, so a push to `main` is how you find out whether the code compiles.
- Tools present: `git`, `gh` (logged in as `Bellatorius`, with `repo` and `workflow` scopes),
  Python 3.13 (with the `cryptography` package, used once to make the signing key).
- Git identity is set **in this repo only**: the owner's name plus their GitHub
  `noreply` address, so their private email never lands in the public history.
- The app has never been run on an emulator here. The owner tests on their own phone
  by installing the APK from Releases.

## Rules from the owner

- **No AI attribution.** Do not add `Co-Authored-By: Claude …` trailers or
  "Generated with Claude Code" lines to commits or PRs. The history was rewritten once to
  remove them. Commits should show only the owner.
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
Dependencies: androidx core-ktx, appcompat, material. Lint does not fail the build.

## Code map

`app/src/main/java/com/dhikr/bubble/`

| File | What it does |
|---|---|
| `data/Db.kt` | SQLite (no Room). Tables `dhikr`, `session`, `click` (one row per tap, used for all stats), `routine`. Data classes `Dhikr`, `Session`, `Step`, `Routine`. Schema version 5; `onUpgrade` migrates from every older version. |
| `data/Stats.kt` | Turns per-day counts into today/week/month/year, streaks, best day, chart bars. Week start follows the locale. |
| `BubbleService.kt` | Foreground service (`specialUse`) that owns the overlay window. Touch handling (tap, hold, drag, drop on ✕), countdown and routine steps, vibration, notification with Undo/End. |
| `BubbleView.kt` | Draws the bubble: name (wrapped to fill the circle), count, nothing, or a symbol; progress ring; count-down number for the last N; "next dhikr" announcement; ✓ when done. |
| `BubbleState.kt` | `BubbleState`: in-memory state of the running session that the screens listen to. `Prefs`: settings and the running routine (saved so it survives a service restart). |
| `BaseActivity.kt` | Shared screen code: permission flow, start dialogs (count up/down), bubble editor, routine editor, settings dialogs, crash report dialog, `fitScreen()` (edge-to-edge insets and 720dp max width). |
| `MainActivity.kt` | List of bubbles and routines, the running-session card, the menu. |
| `DetailActivity.kt` | Statistics, charts and session history for one bubble. |
| `BarChartView.kt` | Small custom bar chart. |
| `DhikrApp.kt` | Application class: stores uncaught crashes (shown on next launch), app language helpers. |

Resources: `res/values/strings.xml` (English) and `res/values-ar/strings.xml` (Arabic) must
have the same keys. The in-app language uses AppCompat per-app locales; the service applies
it to itself on Android 12 and older (`withAppLocale()`).

## How counting works

- Starting a bubble asks: **Count down** from N (default: the bubble's target, else 33) or
  **Count up**.
- A routine is a list of `Step(dhikrId, count)`. The service runs one DB `session` per step,
  so each dhikr's statistics stay correct. When a step reaches 0, the service ends that
  session, starts the next one, shows the next name on the bubble for about 2 seconds, and
  vibrates. After the last step, the bubble shows ✓ and closes.
- While counting down, the bubble shows its usual face (name, symbol or nothing) until only
  `Prefs.reveal` taps are left (default 6, set in the menu). Then it shows the remaining number.
- Vibration uses the ALARM usage on purpose: Android drops touch-type vibrations from apps
  that aren't on screen.

## Open issues and unverified behaviour

- The owner reported that holding the bubble about 4 seconds "takes me to the app". No code
  path that opens the app was found. Touch handling was hardened and a crash recorder was added.
  If it happens again, ask for the text from the "Something went wrong" dialog and the
  phone model.
- None of these have been checked on a real device by the developer: the vibration fix,
  long-name wrapping, Arabic layout, routines, countdown, and the layout on tablets and in
  landscape. They compile in CI, and the owner tests them.
