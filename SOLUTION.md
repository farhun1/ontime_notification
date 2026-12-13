# Late notifications on Redmi Turbo 5 Max (HyperOS 4, Android 17): problem and solution

## Problem

Calls don't ring and messages (2x WhatsApp, Signal, Teams) arrive late, or only after opening the app. Worse on mobile data. Autostart, pinning and battery-optimization-off were already applied and did not help.

## Cause (from ADB logs, 13 Dec 2026)

1. **HyperOS "Greeze" freezes Google Play services on every screen-off.** Play services owns the single Google push (FCM) connection that WhatsApp, Signal, Teams and most apps depend on. While it is frozen, no push reaches them.
   - ~62 freezes per space in ~13 h, ~506 min frozen in total, median 177 s, longest 33 min.
   - It is thawed only by events (screen on, a broadcast, a service start, a content-provider call), never by an incoming packet.
2. **Per-app settings worked where they were applied.** WhatsApp (both spaces) and Xiaomi's own push service were never frozen. Play services has no such exemption.
3. **Autostart still blocked for some apps** (Shirtology, Domino's, Gmail). 26 push messages to Shirtology were cancelled in 2 h. HyperOS resets this setting over time.
4. **Mobile data (not reproduced, phone was on Wi-Fi):** Google's push connection reconnected 149 times and the heartbeat is ~17 min, likely longer than the carrier's idle timeout, so the connection dies silently.

## What cannot be done

The freezer's controls (`cmd greezer`, PowerKeeper config provider) are closed to every app, including Shizuku (shell uid). No app can exempt Play services directly. Google's gservices settings (mobile heartbeat) are not writable from the shell either.

## Solution

### 1. Manual step, once (the reliable fix)
Settings > Apps > Manage apps > **Google Play services** (show system apps) > Battery saver > **No restrictions**. Do it in the main space **and** in the second space (XSpace). The app has a button that opens this screen.

### 2. OnTime app (Kotlin, Jetpack Compose Material 3, uses Shizuku)
- **Push health:** per-space frozen minutes and longest freeze (from `dumpsys greezer`), Google push link state, reconnect count, heartbeat, and count of push messages blocked by autostart.
- **Apply fixes**, in two tiers (both spaces):
  - **Autostart for every push app** (`appops 10008`). This stops HyperOS cancelling push broadcasts and costs no battery until a push arrives.
  - **Full fix for ticked apps only:** `RUN_ANY_IN_BACKGROUND`, `RUN_IN_BACKGROUND`, doze whitelist, active standby bucket. Pre-ticked: Play services, Xiaomi push, WhatsApp, Signal, Teams, Messenger, Gmail and other common messengers. Ticking or unticking an app applies or removes its full fix immediately (per-app control).
  - Re-applied automatically every 6 h by the keeper.
- **Keeper:** every 1-15 min (default 3) an exact alarm sends an explicit broadcast to `com.google.android.gms/.gcm.nts.SchedulerReceiver` in each space. This was verified to thaw Play services (Greeze reason `bc_action`). It re-freezes within ~6 s, so this is a workaround, not a cure.
- **Before/after:** compares frozen time and longest freeze before and after the keeper was switched on.

### WhatsApp OnTime tab (calls not ringing, both WhatsApps)
- Cause (verified): WhatsApp rings through its own full-screen call screen. HyperOS blocks it: `USE_FULL_SCREEN_INTENT` is `ignore` at the uid level, and MIUI op 10021 ("pop-up while in background") is `ignore`, in both spaces. The phone logged rejected call screens 12 h ago (clone) and 2 days ago (main).
- The Android "Call notifications" sound keeps turning off because WhatsApp deletes that channel and recreates it silent (`voip_notification_9` … `37` in the clone). That channel isn't what rings.
- **Fix calls** allows full-screen intent, 10021, 10020 (lock screen) and 10008 (autostart) at both uid and package level; the keeper re-applies it every 6 h. Set the ringtone inside WhatsApp (Settings > Notifications > Calls).

### Undo
- Before changing any setting, OnTime records its original value (both app-op levels, standby bucket, doze whitelist) in `original-state.tsv` in its private storage. Only the first value is kept, so it's the true original.
- **Undo all changes** (Push tab) restores everything and switches the keeper off. **Undo WhatsApp fix** restores only the four call-screen permissions. Unticking an app restores its background/standby/doze originals and keeps autostart.
- Not covered: the Play services battery-saver setting (set by hand) and OnTime's own permissions.

### 3. Build and versioning (GitHub Actions)
- `VERSION` holds the major number `1`. Every push builds `1.<run number>` (1.1, 1.2, 1.3 ...); the run number is also the versionCode, so each build updates the previous one.
- The APK is uploaded as an artifact on every push. On the default branch a GitHub Release is created.
- Signed with a private release key kept outside the repo and passed to CI through repository secrets (see README, Signing). Every build is signed with the same key, so updates install over each other.

## Verified so far
- Phase 0 on the phone: the broadcast poke thaws Play services in both spaces; shell can set autostart/background/doze/standby.
- Unit tests for the parsers pass; the release APK builds locally (`1.0.7`).

## Not verified
- Install and run on the device (blocked: **Install via USB** is off / phone locked).
- Whether the ~6 s thaw is long enough to deliver a waiting message.
- Mobile-data behaviour.

## Risks
- More wake-ups cost some battery (interval is adjustable).
- Shizuku must be restarted after every reboot.

## Next steps
1. Enable Install via USB (or install the APK manually) and grant Shizuku access.
2. Apply fixes, set Play services to No restrictions in both spaces.
3. Run the keeper 1-2 h with the screen off; compare Push health before/after.
4. Test messages and calls on Wi-Fi and on mobile data.
