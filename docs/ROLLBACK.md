# Rollback runbook (P11-T02)

**Status: written, not rehearsed.** No phone or emulator was available where
this was written, so every step below is unexecuted. Step 6 is the rehearsal;
until it has been done on a device with a real layout and real saves, P11-T02 is
open.

The rule this runbook protects: a player's **`controls.json`, its backups, the
saved preferences and the game installation** survive a downgrade. Nothing here
may delete them.

## What "rollback" means for this app

Two different moves, often confused:

| Move | When | What changes |
|---|---|---|
| **Engine rollback** | A new `libpes17.so` misbehaves | `tools/engine_pin.sh` names the previous engine; the app ids stay |
| **App rollback** | The new build itself is wrong | An older apk is installed over the new one (same package, lower versionCode) |

An Android downgrade is only accepted when the apk is signed with the **same
key** as the installed one. A debug build and a release build cannot replace
each other; that is a fresh install, not a rollback.

## Engine rollback (preferred, no reinstall)

1. Stop the game; note `versionName` and the `libpes17.so` hash in `game.log`
   (the runtime prints both at start).
2. Pick the previous engine's two values. They are recorded in
   `docs/IMPLEMENTATION_PROGRESS.md` §4, one row per engine.
3. Set `ENGINE_SO_SHA256` (and `ENGINE_APK_SHA256` if the container changed) in
   `tools/engine_pin.sh`, then run `tools/fetch_engine.sh /tmp/prebuilt`. It
   refuses a library that does not hash to the pin — that refusal is the check,
   do not bypass it.
4. Build and install with the same key as the installed app:
   `./gradlew :app:assembleRelease -PprebuiltNative=/tmp/prebuilt`.
5. Start the game, confirm the new `libpes17.so` hash in `game.log` matches the
   pin, and that the layout still loads.

## App rollback (apk over apk)

1. Keep the previous signed apk. Every build handed out must be kept; the pin
   rows do not contain the apk bytes.
2. `adb install -r -d <previous.apk>` — `-d` allows the lower versionCode,
   `-r` keeps app data. Never use `adb uninstall` or **Clear storage** while
   trying to roll back: both destroy `controls.json` and the saves.
3. If the installer refuses the downgrade, the signatures differ. Stop: fix the
   signing, do not force an uninstall.

## What must still be true afterwards

Check on the device, in this order:

1. The app starts and the launcher shows the version and the engine it expects.
2. `Android/data/com.pes2017.recomp/files/controls.json` exists, parses, and the
   pad on screen matches it (the settings page's Restore default is *not* used).
3. `controls.backup.json` is present and newer than the last save.
4. Preferences survived: language, frame-rate limit, resolution and the pad
   stance are what they were.
5. The game still starts from the launcher and reaches a match.
6. Saves still load in-game (one match, one save slot).

## Rehearsal record (to fill in on a device)

| Field | Value |
|---|---|
| Date and device | — |
| Installed build before | — (`versionName`, versionCode, engine hash) |
| Build rolled back to | — |
| Install command and exit | — |
| `controls.json` before / after | — (same bytes? same layout on screen?) |
| Preferences before / after | — |
| Match reached, save loaded | — |
| Problems seen | — |
