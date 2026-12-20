# PES2017-tfix30 Baseline

## Baseline identity

- Baseline name: `PES2017-tfix30`
- Original APK: `PES2017-tfix11-halfstep-LS-DPAD-DISABLED-unsigned.apk`
- SHA-256: `9ef3852b61b309ede3016e7249849af20e76dbb81ed53a9f3071b3ac1e259182`
- Size: `58,666,939 bytes`
- Package: `com.pes2017.recomp`
- versionCode: `63`
- versionName: `V0.2.5-native`

## Build characteristics

- Native engine libraries are unchanged from the supplied source APK.
- Automatic Left Stick-to-D-pad synthesis is disabled in the application layer.
- Physical D-pad and manual Left Stick Menu/Match switching code were preserved.
- Gameplay verification has not yet been performed.
- APK is unsigned and requires signing before installation.

## Baseline preservation rules

This APK is the reference point for future work on `tfix30`.

- Never silently replace the baseline APK.
- Never modify the baseline binary in place.
- Future builds must be separate output artifacts.
- Future changes must be traceable to this baseline.
- Preserve all existing native libraries unless a future task explicitly authorizes a native-engine modification.
- Do not claim runtime verification that has not occurred.
