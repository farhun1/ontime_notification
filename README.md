# OnTime

Fixes late/missing push notifications on Xiaomi HyperOS. HyperOS freezes Google Play services (the process that receives every push) when the screen is off. OnTime reduces that with [Shizuku](https://shizuku.rikka.app/).

1. Install the APK, start Shizuku, tap **Grant access**.
2. **Apply fixes** sets autostart, background, doze and standby for every push app (main + second space). HyperOS resets some of these, so the keeper re-applies them every 6 h.
3. Open **Google Play services > Battery saver > No restrictions** (main space and second space). This is the one fix an app cannot make.
4. Turn on **Keeper**: it briefly thaws Play services at the chosen interval. Compare "before" and "with keeper" in Push health.
