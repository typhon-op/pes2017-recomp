# GPU profiles (P3) — 2026-12-11

The database is `android/app/src/main/assets/gpu_profiles.json`. A profile
states only the fields it overrides; an absent field keeps the player's stored
value. `GpuRouter` layers, least to most specific: stored value → economy mode
(≤4 GB RAM) → matched profile → the player's per-field overrides. Nothing a
profile states is written back, so changing or removing a profile never edits
the player's settings.

## Matching order

1. Exact Vulkan device id (`deviceIds`).
2. Vulkan device-name substring (`names`), in file order.
3. Vendor id, for entries that carry **no names** (a vendor-only entry).
4. Numeric Adreno fallback, documented below.
5. `generic`, which overrides nothing.

Step 3 deliberately ignores entries that carry names. Before 2026-12-11 every
Adreno profile carried `vendorId: 20803`, so an unknown Qualcomm part matched
the first Adreno entry — the measured `adreno-650` configuration — by vendor.
Now a named entry is reached by its name only.

## Numeric Adreno fallback

`GpuProfiles.adrenoFamily(name)` reads only the model number from a name shaped
`adreno[^0-9]*([0-9]{3})`, case-insensitively:

| Model | Profile |
|---|---|
| 600–699 | `adreno-6xx` |
| 700–799 | `adreno-7xx` |
| 800–899 | `adreno-8xx` |
| anything else, or no number | no match (falls to generic) |

`Adreno (TM) 650` is answered by name before this rule, so the measured profile
is unchanged. `Adreno`, `Adreno 6xx`, `Mali-G57` and `PowerVR` never match the
rule.

## sunShadow (E5)

`settings.sunShadow: true` turns the sun shadow pass off through
`PES17_SUN_SHADOW_OFF=1`. It is not `settings.shadows`, which controls the
title's vertex shadow buffer (`PES17_NO_SHADOW`). Absent means "not stated".
No shipped profile sets it: no sun-shadow setting has been measured on a
device. The field exists so a future measured profile can state it, and the
switch is host-tested.

## Entries corrected on 2026-12-11

- `mali-g52`: no longer forces `crowdLevel: 0` or `shadows: false`. Those were
  a Lowest-preset choice, not a measurement. Scene size, frame rate, MSAA, FSR
  and anisotropy stay at their safe Low values. Unverified.
- `powervr`: a documented generic fallback. It states no settings and changes
  nothing; no PowerVR device has been measured.

`adreno-650` is untouched: measured, scene 75 %, MSAA on, FSR off, 60 FPS,
4× anisotropy, crowd full, vertex shadow buffer on. FSR stays off because that
is what was measured on the S20 FE; the other high-tier entries enable it
without a measurement.

## Driver-aware matching

Not implemented. The app can read the loaded driver's description, but an
imported driver does not give a stable identity across devices, and no profile
has been measured on an imported driver. Keying a profile on
(driver, GPU) would therefore be a guess. The limitation is recorded here and
in the tracker; the driver page already says when an imported driver failed and
the system driver is in use.
