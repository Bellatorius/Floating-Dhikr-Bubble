# Floating Dhikr Bubble

An Android counter that floats over your other apps. You pick a bubble, start a session,
and tap the bubble from anywhere on your phone to count.

## How it works

1. Open the app and tap **New bubble**. Give it a name (type your own, e.g. "yes", or pick
   a quick dhikr like سبحان الله), a colour, and an optional target per round (e.g. 33).
   Choose what the bubble shows: the **name**, the live **count**, **nothing**, or an
   Islamic **symbol** (ﷲ, ۞, الله, ☪, 📿, 🕌). Long names wrap onto several lines to fill the bubble.
2. Tap **Start** on that bubble. The first time, Android asks for **Display over other apps**.
   Turn it on and come back.
3. The bubble now floats over every app:
   - **Tap** to count +1 (with a light vibration).
   - **Hold** it to see how many you've counted this session, without opening the app.
     The count stays on the bubble while your finger is down.
   - **Drag** it to move it. It snaps to the screen edge.
   - **Drop it on ✕** at the bottom of the screen to end the session.
   - The notification shows the live count and has **Undo −1** and **End session** buttons.
4. In the app, tap a bubble to see its statistics:
   - Today, yesterday, this week, last week, this month, this year, all time
   - Number of sessions, average per session, best session, average per active day
   - Current and longest streak, active days, best day
   - Bar charts for the last 7 days, the last 30 days, weeks and months, plus taps by time of day
   - Every session with its date, length and count. Long-press a session to delete it.

The app is in **English and Arabic** (menu → Language), and follows your phone's
language by default. The menu also has vibration on/off, vibration strength and bubble size.

If you set a target, a ring on the bubble fills up as you count, and the phone vibrates
each time you reach the target.

## Download

Every push to `main` builds the APK with GitHub Actions and publishes it under
[Releases](../../releases/latest). Download `FloatingDhikrBubble-*.apk` on your phone and open
it to install. You may need to allow installing apps from your browser or file manager.

All builds are signed with the same key (`app/signing.p12`, password `android`), so a
new version installs over the old one and keeps your data. This key is public on purpose,
like Android's debug key. It is only there so updates install smoothly. It is not meant
for a Play Store release.

## Build locally

You need JDK 17 and the Android SDK:

```bash
gradle assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

Requires Android 8.0 (API 26) or newer.
