# PES 2017 tfix31 Baseline Recovery

**Status:** recovery branch created; Kotlin D-pad patch restored; engine pin corrected; native engine hash verified; checkpoint committed and pushed to `tfix31`. No APK was rebuilt or device-tested.

---

## 1. Branch and starting point

- New branch: `tfix31`
- Created directly from: `b11aaab9c42035b89e80042b3973406ff6b6a101`
- Starting branch was `tfix30` at `12d5bd604f9fec2ba5bd562a3e3844b024f40702`.
- `tfix30` and the preserved baseline APK were not modified.
- The preserved baseline APK on `tfix30` still hashes to `9ef3852b61b309ede3016e7249849af20e76dbb81ed53a9f3071b3ac1e259182` (`baseline/PES2017-tfix30-base-unsigned.apk`).
- No existing branch was changed. `origin/tfix11` points at `b11aaab9c42035b89e80042b3973406ff6b6a101`.

---

## 2. Exact files changed

Committed source changes on `tfix31` (checkpoint commit `a4c5c52dbc26a2993de38bea74ff488fecb5cb81`):

1. `android/app/src/main/java/com/pes2017/recomp/NativeBridge.kt`
2. `android/app/src/main/java/com/pes2017/recomp/TouchOverlayView.kt`
3. `tools/engine_pin.sh`

Added report (not committed):

4. `docs/PES2017_TFIX31_BASELINE_RECOVERY.md`

No native source, Vulkan code, GPU profile, texture, thermal, or performance file was changed.

---

## 3. Recovered D-pad synthesis patch

The tested APK differs from the `b11aaab` container only in `classes3.dex`. Its recovered smali diff changes two classes. The Kotlin source now has the same four changes:

| Place | Recovered tested `classes3.dex` behavior | Kotlin equivalent |
|---|---|---|
| `NativeBridge.load()` | After `loaded = true`, calls `nativeDpadSynthesis(false)`. | Added direct `nativeDpadSynthesis(false)` after `loaded = true`. |
| `NativeBridge.probeDpadSynthesis()` | Calls `nativeDpadSynthesis(false)` instead of `true`. | Probe now passes `false`. |
| `TouchOverlayView.pushState()` | Removes the `stickArrows.bits(rawLx, rawLy)` OR branch. Only `stickArrows.clear()` remains, under `if (!NativeBridge.dpadSynthesis)`. | Removed the `else` branch that produced arrow bits; exact same `clear()` guard remains. |
| `TouchOverlayView.syncDpadSynthesis()` | Calls `setDpadSynthesis(false)` instead of `setDpadSynthesis(!dpadOnScreen())`. | Always calls `NativeBridge.setDpadSynthesis(false)`. |

Expected behavior:

- Native Left Stick-to-D-pad synthesis is always disabled.
- The app never adds D-pad bits from `StickArrows`; the only remaining use is `clear()`.
- Physical D-pad drawing, hit testing, and physical D-pad input bits were not changed.
- The manual Left Stick MATCH/MENU switch (`StickSwitch`, preferences, and stick axis path) was not changed.
- No automatic Left Stick-to-D-pad input remains.

**Verification level:** source-level equivalence to the recovered tested smali diff. The Kotlin code was not compiled or run on a device here because the Android build toolchain is missing (see section 6).

---

## 4. Engine pin correction

`tools/engine_pin.sh` at `b11aaab` was stale and still named the older `90785c4` engine. It was corrected to the tested working engine:

| Field | Old value | New value |
|---|---|---|
| `ENGINE_COMMIT` | `90785c4` | `b11aaab` |
| `ENGINE_REPO_COMMIT` | `90785c4dc72c8f2478bb459465a1ae286228de33` | `b11aaab9c42035b89e80042b3973406ff6b6a101` |
| `ENGINE_APK_SHA256` | `58dc5f88…` | `5933d3a1a797eb5c696d791ac9a45545641324d77022e489430071a8a6122ef2` |
| `ENGINE_SO_SHA256` | `1a4e082e…` | `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` |

Comments and sizes in the pin were updated to match the `b11aaab` container (58,744,771 bytes) and library (139,510,424 bytes).

---

## 5. Native engine hash comparison

Verified by extracting the libraries and computing SHA-256:

- Committed container at `b11aaab`: `android/app/build/outputs/apk/debug/app-debug.apk`
  - SHA-256: `5933d3a1a797eb5c696d791ac9a45545641324d77022e489430071a8a6122ef2`
  - Size: 58,744,771 bytes
- `lib/arm64-v8a/libpes17.so` from that container:
  - SHA-256: `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`
  - Size: 139,510,424 bytes
- `lib/arm64-v8a/libpes17.so` from the preserved tested baseline APK:
  - SHA-256: `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`
  - Byte-for-byte identical (`cmp` passed).

No other engine was substituted. `tfix11`/`tfix30` were not altered.

---

## 6. Test and build verification

Passed checks:

- `bash -n tools/engine_pin.sh tools/fetch_engine.sh`: syntax OK.
- `bash tools/fetch_engine.sh --check`: exit 0; reports the `b11aaab` committed container is obtainable and shows the corrected hashes.
- `bash tools/fetch_engine.sh /tmp/tfix31-prebuilt --from=<extracted libpes17.so>`: exit 0; pin accepted the library and staged `b67a636a…` `libpes17.so`. (Only a non-fatal warning about missing NDK `libc++_shared.so` appeared.)
- Targeted native header test, compiled directly with host `g++ -std=c++20 -I runtime tests/stick_arrows_test.cpp`: `15 checks, 0 failed`. This confirms the native Left Stick arrow helper itself is untouched.

Not run / blocked:

- Kotlin compilation and Android unit tests (`:app:testDebugUnitTest`): no full JDK (`javac` absent; only `/tmp/jre` runtime exists) and no Android SDK.
- Debug/release APK assembly (`:app:assembleDebug` / `assembleRelease`): no Android SDK (`platforms;android-35`, `build-tools;35.0.0`, `android.jar`), no Gradle dependency cache, no full JDK.
- From-source native rebuild (`libpes17.so`): `ppc/` generated guest code is absent (gitignored), the owner's `default.xex` is absent, and the build toolchain is absent (Android NDK r28c, CMake, Ninja, XenonRecomp build output).
- Device/runtime verification: no adb device and no signing key present; the rebuilt app was not installed.

No complete APK build was possible in this environment. The tested engine and container bytes are still directly recoverable and verified from `b11aaab`.

---

## 7. Missing dependencies for a complete build

To build and test an APK in this environment, add:

1. A full JDK 17 (with `javac`), not just the JRE.
2. Android SDK platform 35, build-tools 35.0.0, and `android.jar`.
3. Gradle dependencies for the Android project (network access or a prepared Gradle cache).
4. For a from-source native engine rebuild instead of the pinned prebuilt engine:
   - the player's `default.xex` (not in the repository),
   - generated `ppc/` guest sources from XenonRecomp,
   - Android NDK r28c,
   - CMake 3.22.1+ and Ninja.

For installation testing, a signing key is also needed; the tested baseline APK is unsigned.

---

## 8. Untouched state

- `tfix30` ref remains `12d5bd604f9fec2ba5bd562a3e3844b024f40702`.
- Preserved baseline APK blob on `tfix30` remains hash `9ef3852b61b309ede3016e7249849af20e76dbb81ed53a9f3071b3ac1e259182`.
- Checkpoint commit `a4c5c52dbc26a2993de38bea74ff488fecb5cb81` was created on `tfix31` and pushed to `origin/tfix31`.
- Remote branch URL: https://github.com/typhon-op/pes2017-recomp/tree/tfix31
- No APK was rebuilt or device-tested. The baseline and engine hashes remain unchanged.
- Working tree is clean except for the pre-existing unrelated untracked file `docs/PES2017_BASELINE_PROVENANCE.md`.

---

## 9. Preservation checkpoint

- Checkpoint commit hash: `a4c5c52dbc26a2993de38bea74ff488fecb5cb81`
- Remote branch URL: https://github.com/typhon-op/pes2017-recomp/tree/tfix31
- Committed files:
  1. `android/app/src/main/java/com/pes2017/recomp/NativeBridge.kt`
  2. `android/app/src/main/java/com/pes2017/recomp/TouchOverlayView.kt`
  3. `tools/engine_pin.sh`
  4. `docs/PES2017_TFIX31_BASELINE_RECOVERY.md`
- Successful checks: engine pin syntax, `fetch_engine.sh --check`, prebuilt extraction/hash, targeted native header test (15/0), baseline APK hash, engine lib hash.
- Missing build dependencies: full JDK 17, Android SDK 35, Gradle cache, owner XEX/`ppc/`, NDK r28c, CMake, Ninja; signing key for install testing.
- No APK was rebuilt or device-tested. The baseline APK hash remains `9ef3852b61b309ede3016e7249849af20e76dbb81ed53a9f3071b3ac1e259182` and the preserved engine hash remains `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`.
