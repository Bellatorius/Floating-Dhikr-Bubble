# Floating Dhikr Bubble

An Android counter that floats over your other apps. You pick a bubble, start a session,
and tap the bubble from anywhere on your phone to count.

<p align="center">
  <img src="docs/screenshots/main.png" width="230" alt="Main screen">
  <img src="docs/screenshots/bubble.png" width="230" alt="The bubble floating over the home screen">
  <img src="docs/screenshots/arabic-dark.png" width="230" alt="Arabic, dark mode">
</p>

## Screenshots

| | |
|---|---|
| <img src="docs/screenshots/main.png" width="260"> | **Main screen.** The green header shows the day and the Hijri date. Below it: the **Poke friends** card, your **routines** as cards you swipe sideways, and your **bubbles**. Tap ▶ to start one, or the gold **New bubble** button to add your own. |
| <img src="docs/screenshots/bubble.png" width="260"> | **The bubble.** Once started it floats over every app. Tap it to count, hold it to see the count, drag it to move it, drop it on ✕ to stop. The ring fills up as you go. |
| <img src="docs/screenshots/session.png" width="260"> | **A running session.** Back in the app, the top card shows what you're counting: the gold ring with how many are left, "23 left · 1 of 4" for a routine, a bar for the whole routine, and **Stop**. |
| <img src="docs/screenshots/poke-friends.png" width="260"> | **Poke friends.** Your friend code and its QR code. Friends scan it with **Scan QR** (or type the code) and appear under **People**. Tap **Poke** to send them a dhikr to say. |
| <img src="docs/screenshots/poke-bubble.png" width="260"> | **A poke arrives** as a pink bubble with a 🫵 on it, over whatever app is open. Hold it to see who sent it, tap it to count it down. |
| <img src="docs/screenshots/reminders.png" width="260"> | **Random reminders** (menu → Random reminders). The bubble pops up by itself with a dhikr to say once or 3 times, as often as you choose, only between the hours you set. |
| <img src="docs/screenshots/arabic-dark.png" width="260"> | **Arabic and dark mode.** The whole app is in English and Arabic (right to left), and follows the phone's dark mode. |

## How it works

1. Open the app and tap **New bubble**. Give it a name (type your own, e.g. "yes", or pick
   a quick dhikr like سبحان الله), a colour, and an optional target per round (e.g. 33).
   Choose what the bubble shows: the **name**, the live **count**, **nothing**, or an
   Islamic **symbol** (۞, ☪, 📿, 🕌, ✦). Long names wrap onto several lines to fill the bubble.
2. Tap the round **▶** button on that bubble and choose **Count down** from a number (e.g. 33) or
   **Count up**. When counting down, each tap takes one off. The bubble keeps showing its name
   or symbol until the last 6, then shows the number left. You can change the 6 in the menu. The first time, Android asks for **Display over other apps**.
   Turn it on and come back.
3. The bubble now floats over every app:
   - **Tap** to count +1 (with a light vibration).
   - **Hold** it to see how many you've counted this session, without opening the app.
     The count stays on the bubble while your finger is down.
   - **Drag** it to move it. It snaps to the screen edge.
   - **Drop it on ✕** at the bottom of the screen to end the session.
   - The notification shows the live count and has **Undo −1** and **End session** buttons.
4. **Routines** count several dhikr in a row. Tap **New routine**, add each dhikr with its
   number, e.g. سبحان الله 33 · الحمد لله 33 · الله أكبر 34. The **after-prayer tasbih** button
   fills that in for you. When one dhikr reaches 0, the bubble shows the next one's name,
   vibrates and starts counting it down. After the last one it shows ✓ and closes.
5. **Random reminders** (menu → Random reminders): the bubble pops up by itself at random
   times with a dhikr to say **once or 3 times**. You choose how often (about every 15 min to
   3 hours), the hours it may appear (e.g. 8:00–22:00), and which adhkar. Tap it to count
   down. It stays until you say it. If more reminders come before you do (say every 30 min
   while the phone sat for 2 hours), they **stack up**: a small number on the bubble shows how
   many are waiting, and you say each one in turn.
6. **Poke friends** (the card at the top of the main screen): type your name once and you get a
   **friend code** like `K7P-2QX` and its QR code. No sign-up or password. A friend taps
   **Scan QR** in the app and points the camera at your QR (or types your code), and you can then
   poke each other with a dhikr. Scanning your QR with the phone's own camera opens the app too. A poke pops up as a pink
   bubble with a 🫵 on it; hold it to see who sent it. Pokes arrive within seconds, free.
7. Tap a bubble in the list to edit it, long-press it to delete it.

The app comes with **18 common adhkar** (تسبيح، تحميد، تكبير، استغفار، الصلاة على النبي ﷺ،
أذكار الصباح والمساء…), each with its usual count, and three ready routines: تسبيح بعد الصلاة,
أذكار الصباح والمساء and الباقيات الصالحات. You can edit or delete any of them.

The app is in **English and Arabic** (menu → Language), and follows your phone's
language by default. The menu also has vibration on/off, vibration strength and bubble size.

If you set a target, a ring on the bubble fills up as you count, and the phone vibrates
each time you reach the target.

## Download

See [HANDOVER.md](HANDOVER.md) for how the project and its build are set up.

Every push to `main` builds the APK with GitHub Actions and publishes it under
[Releases](../../releases/latest). Download `FloatingDhikrBubble-*.apk` on your phone and open
it to install. You may need to allow installing apps from your browser or file manager.

All builds are signed with the same key (`app/signing.p12`, password `android`), so a
new version installs over the old one and keeps your data. This key is public on purpose,
like Android's debug key. It is only there so updates install smoothly. It is not meant
for a Play Store release.

## Test on a Windows PC (no phone needed)

```powershell
powershell -ExecutionPolicy Bypass -File tools\setup-emulator.ps1   # once: JDK, Android SDK, emulator (~2.5 GB)
powershell -ExecutionPolicy Bypass -File tools\run-emulator.ps1     # build, start emulator, install, open
powershell -ExecutionPolicy Bypass -File tools\run-emulator.ps1 -Latest   # use the newest GitHub release instead
```

In the emulator the mouse acts as your finger (click = tap, hold = long press, drag = drag).

## Build locally

After `tools\setup-emulator.ps1` (or with your own JDK 17 + Android SDK):

```bash
gradle assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

Requires Android 8.0 (API 26) or newer.
