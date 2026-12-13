# OnTime

Fixes late/missing push notifications on Xiaomi HyperOS. HyperOS freezes Google Play services (the process that receives every push) when the screen is off. OnTime reduces that with [Shizuku](https://shizuku.rikka.app/).

1. Install the APK, start Shizuku, tap **Grant access**.
2. **Apply fixes** sets autostart, background, doze and standby for every push app (main + second space). HyperOS resets some of these, so the keeper re-applies them every 6 h.
3. Open **Google Play services > Battery saver > No restrictions** (main space and second space). This is the one fix an app cannot make.
4. Turn on **Keeper**: it briefly thaws Play services at the chosen interval. Compare "before" and "with keeper" in Push health.

Versioning: `VERSION` holds the major number (`1`). CI appends the run number as the minor (`1.1`, `1.2`, `1.3` ...) and uses it as versionCode, then publishes `OnTime-<version>.apk` as an artifact and, on the default branch, a GitHub Release.
## Signing

The release key is never in this repository. CI reads it from two repository secrets (Settings > Secrets and variables > Actions):

- `ONTIME_KEYSTORE_BASE64`: the keystore file, base64-encoded
- `ONTIME_KEYSTORE_PASSWORD`: its password (store and key use the same one; the key alias is `ontime`)

Without them the build stops with an error. Keep a backup of the keystore and password: every update must be signed with the same key, and a lost key means users must uninstall to update.

Local release build: set `ONTIME_KEYSTORE` (path to the keystore) and `ONTIME_KEYSTORE_PASSWORD`, then `./gradlew assembleRelease`. Without them the release APK is unsigned.
