# OnTime

An Android app that gets notifications and calls through on time on Xiaomi phones running HyperOS.

## The goal

On HyperOS, messages often arrive late and calls (WhatsApp in particular) show up as "missed call" after the caller has already hung up. Usually they appear only once you unlock the phone or open the app. Turning off battery optimization, enabling autostart and pinning the app don't fix it. OnTime's goal is for notifications and calls to arrive while the screen is off, including for cloned apps in the second space (dual apps).

## Why it happens

- **HyperOS freezes Google Play services when the screen turns off.** Play services holds the single push connection (FCM) that WhatsApp, Signal, Teams, Gmail and most other apps depend on. While it's frozen, no push gets through. HyperOS thaws it only on certain events (screen on, a broadcast, a service start, a provider call), never because a packet arrived.
- **HyperOS drops pushes for apps that aren't allowed to autostart**, and resets that permission over time.
- **WhatsApp's call screen is blocked**, because HyperOS denies its full-screen and "pop-up while in background" permissions.
- No app can exempt Play services from the freezer. The freezer's controls are closed even to the shell user, and some HyperOS builds hide the Play services "No restrictions" battery option.

## What OnTime does

- **Keeper:** an alarm-clock alarm (not slowed by Doze) sends Play services a small broadcast every 30 seconds to 15 minutes (default 1 minute), re-armed before each run, with a watchdog alarm that restarts it if it ever dies. That thaws it, so waiting messages and calls are delivered. This needs **no Shizuku**. It wakes the main space and the second space from a single install.
- **Apply fixes** (through Shizuku): allows autostart for every app that receives pushes. Apps you tick also get the full fix: background allowed, doze exempt and active standby bucket. Both spaces are covered. The keeper re-applies these every 6 hours, because HyperOS resets some of them.
- **WhatsApp OnTime tab:** shows, for each WhatsApp in each space, whether the call-screen permissions are allowed. **Fix calls** allows them.
- **Push health:** how long Play services was frozen in each space, the longest freeze, the state of Google's push connection, and the number of pushes HyperOS dropped.
- **Undo:** OnTime records each setting's original value before changing it. **Undo all changes** puts every one back.

## Setup

1. Install the APK from [Releases](../../releases). Install [Shizuku](https://shizuku.rikka.app/), start it, then tap **Grant access** in OnTime.
2. Tap **Apply fixes**, then switch the **Keeper** on. Doing this once while Shizuku runs also grants the permission that lets OnTime wake the second space.
3. Open the **WhatsApp OnTime** tab and tap **Fix calls**.
4. Lock OnTime in recents. Swiping it away, or HyperOS's cleaner, cancels the wake-ups until you open OnTime again.

After that, Shizuku is only needed to re-apply settings every 6 hours. Shizuku stops when the phone restarts, and it can stop when Wi-Fi drops if you started it with wireless debugging. If it's down when a re-apply is due, OnTime shows a "Shizuku stopped" notification.

## Limits

- The keeper is a workaround, not a cure. A call that arrives between two wake-ups waits up to one interval before it rings.
- Waking every minute costs some battery. The interval is adjustable.
- The default alarm-clock wake-ups show an alarm icon, and the lock screen, clock widgets and watches show OnTime's next wake-up instead of your real next alarm (your alarms still ring). Switch "Keep waking while the phone idles" off to avoid that, at the cost of late wake-ups in Doze.
- Made and tested on one HyperOS phone. Other Xiaomi phones should behave the same. On other brands, only the autostart, background and doze fixes apply.

## Build

Kotlin, Jetpack Compose (Material 3), Shizuku API. Min SDK 30.

```sh
./gradlew testDebugUnitTest assembleRelease
```

- `VERSION` holds the major version. GitHub Actions builds every push as `<major>.<run number>`, and the run number is also the versionCode, so each build installs over the previous one. Pushes to the default branch publish a GitHub Release.
- Release signing: the key is never in the repo. CI decodes it from the `ONTIME_KEYSTORE_BASE64` and `ONTIME_KEYSTORE_PASSWORD` repository secrets. Locally, set `ONTIME_KEYSTORE` (path to the `.jks` file) and `ONTIME_KEYSTORE_PASSWORD`; without them the release APK is built unsigned.
