# Plan — 2026-12-11: baseline recovery, checkpoint reuse, graphics work, set-piece wheels, label fixes

Planning only. No source change, no build, no commit. Written after recovery of the
approved APK and the approved engine checkpoint.

Everything below is either a fact read from a file or a command result, or it is
marked as an assumption or as not verified.

---

## 1. What was recovered, and what it shows

### 1.1 The approved APK

| Field | Value | How it was checked |
|---|---|---|
| Link used | `https://storage.to/y91CsrvjU` | The GoFile link `https://gofile.io/d/VNGTNPBD` could not be used: the GoFile content API answers `error-notPremium` for a guest account from this machine. |
| File name at the host | `app-debug-25e3d805.zip` | The host lists the file as a ZIP; the bytes are an APK (`file` reports "Android package"). |
| Bytes | 59,091,499 | `wc -c` |
| SHA-256 | `25e3d805e50c956960f35dad2abe5c828fe347c51438dff140958ad18a014fdf` | `sha256sum` |
| versionName | `V0.3.0-drivers` | Binary manifest string pool |
| versionCode | 68 — read from the Gradle default lines, not from the binary manifest | `android/app/build.gradle.kts:78,81`; the checkpoint is named `vc68` |
| ABI | `arm64-v8a` only | The archive holds one `lib/arm64-v8a/` directory and no other |
| Native libraries | 7 | Listed below |

Native library SHA-256 (all `ELF64`, `DYN`, `AArch64` by `readelf -h`):

| Library | Bytes | SHA-256 |
|---|---|---|
| `libpes17.so` | 139,541,264 | `b9b8c1c0ce2a0c5aa4442d963d57dd4949b794e815b31d0b1c7b5f007c7bb018` |
| `libc++_shared.so` | 1,253,544 | `b17919df195f29b0a238468c04171b93cedcdffbe0d30cdc634327cf7f7889bc` |
| `libarchive-jni.so` | 2,031,592 | `92332de41e661c2a5ce05df65c8a0a6367a99a2cb201e3b3eec7039c9cbc669e` |
| `libhook_impl.so` | 44,104 | `1c747e5ebaa889c42931d0c01e6e86f8be9d71586a73be1ae53ff54c60db2d6e` |
| `libmain_hook.so` | 4,248 | `318548cfd14bd1749de0457943085c0b472c3cccc8281c6694e4f8276f249508` |
| `libfile_redirect_hook.so` | 4,032 | `0a644bb80413aea7063099356c34b6fc16fc75ae81b434ea3f3e4efaf00fc70a` |
| `libgsl_alloc_hook.so` | 4,344 | `13edc89dafb44a01642ed1aa8e2598a017c02136d7205782e721ce48cd9b9a8e` |

Assets present: `assets/gpu_profiles.json` (8,103 B), `assets/shader_cache.bin`
(102,132 B), `assets/licences.txt`.

Reading the manifest also found `android.hardware.vulkan.version`,
`android.hardware.gamepad` and `android.hardware.touchscreen` features, the game-mode
category, and the foreground-service and DUMP permissions.

**Not checked:** the APK signature. `apksigner` is not installed in this workspace.

### 1.2 The engine checkpoint

| Field | Value |
|---|---|
| Approved link used | `https://storage.to/lOqczFxS6` (the GoFile twin `https://gofile.io/d/i6lX1EG3` has the same `error-notPremium` limit) |
| File | `pes17-tfix22-checkpoint-2026-12-11-vc68.tar.zst` |
| Bytes | 910,975,399 |
| SHA-256 | `6a4a3d12bfc382380a50633362e7e8a4e027a46f3bdbfaca8996da88980ef7c9` |
| Format | zstd-compressed tar; `zstd -dc | tar -x` succeeds |
| Extracted size | 3.8 GB |
| Where it was extracted | `/tmp/ckpt` (a separate recovery directory; the archive in `downloads/` is untouched) |
| Owner record | `checkpoint/README-tfix22.md` says branch `tfix22`, commit `78dd925…`, built at `/workspace/chats/605ccb25728da10a1a903b47` |

Contents, with what each proves:

| Path | Contents | Meaning |
|---|---|---|
| `ppc/` | 1,420 generated guest sources + `PROFILE` (`balanced`) | Guest recompilation is done and reusable. |
| `build-android/` | 2.0 GB CMake/Ninja tree, 1,673 object files, `libpes17.so` (464,701,352 B), `libppc_recomp.a` (705,882,678 B), `CMakeCache.txt` | The guest archive and every object are present; the link is complete. |
| `engine/libpes17.so` | 139,541,264 B, `b9b8c1c0…` | **Byte-identical to the library inside the approved APK.** |
| `engine/libpes17-unstripped.so` | 464,701,352 B, `549a9eec…` | The same link before stripping; matches handoff §7.8. |
| `engine/libppc_recomp.a` | 705,882,678 B, `5897de52…` | The whole guest archive. |
| `apk/app-debug.apk` | 59,091,499 B, `25e3d805…` | The same bytes as the approved APK. |
| `build-tests/` | 34 built test binaries | The native test tree, already compiled. |

Build configuration in `CMakeCache.txt`: `ANDROID_ABI=arm64-v8a`, `CMAKE_BUILD_TYPE=Release`,
`PES17_DIAGNOSTICS=OFF`, `PES17_LOGGING=ON`, `PES17_TRACE_INDIRECT=ON`, `PES17_ONLINE=none`,
`PES17_USE_SDL=OFF`. The furthest completed stage is **final link and strip**; nothing
later exists, and nothing earlier is missing.

### 1.3 The relationship between the APK, the checkpoint and the branch

* Local `HEAD` = `78dd925dc0d39e7ead570ec686fc6f2d770005bd`.
* Remote head of `tfix22` (`git fetch` then `rev-parse FETCH_HEAD`) = the same commit.
* The source tree inside the checkpoint is **byte-identical** to the working tree:
  `diff -rq` over `runtime/`, `tests/`, `android/app/src/` and `docs/` reports no
  difference.
* The engine inside the APK equals the engine inside the checkpoint, and the checkpoint
  records the same commit.

**Conclusion: the branch is not behind the APK. There is nothing to reconcile.** The
approved APK came from `tfix22` at `78dd925`, and the repository is exactly that state.
No rebase, no merge, no reset is needed. The working tree was clean at the start of this
round and is unchanged by it.

---

## 2. Checkpoint reuse decision

The checkpoint is **valid and reusable**. It was built at
`/workspace/chats/605ccb25728da10a1a903b47`, which is not this chat's folder, so its
Ninja database names a path this chat does not have.

What that means, in order of preference:

1. **APK packaging needs no engine build at all.** `-PprebuiltNative` with
   `engine/libpes17.so` (`b9b8c1c0…`) and `engine/libc++_shared.so` reproduces the
   approved APK's native payload exactly. This is the path for every app-only task
   (wheels, labels, settings).
2. **An engine rebuild reuses `libppc_recomp.a` and never recompiles the guest.**
   The guest archive (`5897de52…`, 1,673 objects) and `ppc/` are unchanged inputs. A
   runtime-source change needs the changed runtime objects and one link:
   compile those translation units with the same NDK flags recorded in
   `build-android/build.ninja`, then link with the existing `libppc_recomp.a`. This is
   minutes, not the ~50 minutes of a guest rebuild.
3. **Do not drive `ninja` in the restored tree blindly.** Its `.ninja_deps` and
   `build.ninja` hold the old absolute paths, so Ninja would treat all 1,681 edges as
   stale and rebuild the guest tree. If Ninja is wanted, first reconfigure the build
   directory for this path and accept the rebuild; that is the last choice, not the
   first.
4. Keep the archive, and keep `/tmp/ckpt` until the work is done. A fresh extraction is
   25 seconds, so nothing permanent is lost if `/tmp` is cleared.

**Resume stage for any future engine build: link inputs ready, guest compiled, only
runtime translation units that actually change need a compile, then one link.**

---

## 3. Descriptor-limit audit (commit `78dd925`)

The reported claims were checked against the source. All of them hold.

| Claim | Evidence | Result |
|---|---|---|
| Reads five descriptor limits | `pipeline.cpp:1058-1066` fills `DeviceLimits` from `VkPhysicalDeviceLimits` | Confirmed |
| Count is capped at 32 | `descriptor_limits.h:28,56-72`; `bindings.h:30` `kTextureSlots = 32` | Confirmed |
| One count for layout, pool and writes | layout `pipeline.cpp:733-752`; pool `texture_cache.cpp:1122-1130`; writes `texture_cache.cpp:2171-2223` | Confirmed |
| Shaders needing more slots are refused | `renderer_pipelines.cpp:422-440` (linked and whole-pipeline paths); `renderer_libraries.cpp:330` | Confirmed |
| No slot remapping | No remap code exists; slot index is the binding index (`renderer_draw.cpp:330-341`) | Confirmed |
| 0 slots fails start-up with a named reason | `pipeline.cpp:1069-1078` | Confirmed |
| `texture_cache` never writes a binding above the count | loop bound `slots` at `texture_cache.cpp:2205` | Confirmed |
| 34 native tests | `grep -c add_test tests/CMakeLists.txt` = 34; 34 `*-test` binaries in `build-tests/` | Confirmed |
| The descriptor test passes | Compiled here with `g++ -std=c++17 -I runtime tests/descriptor_limits_test.cpp` and run: "descriptor limits: all checks passed" | Confirmed on this host |

Limit of this audit: `ctest` and `cmake` are not installed here, so the full 34-test run
and the engine link were **not** re-run in this round. The 34/34 result is the previous
round's record; the checkpoint carries the built binaries.

### 3.1 What remains open in this area

1. **No evidence that any title shader needs slots 16–31.** The refusal exists, but
   whether a phone with 16 slots loses draws is unknown. Nothing in the tree records a
   shader's slot mask; the mask is runtime data (`translation.textureMask`). This needs
   one device log line, which the code already prints
   (`renderer: shader needs N texture slots …`). Task T-D1.
2. The count is per stage, but the layout is one set with binding = slot for both stages.
   A vertex shader on slot 3 and a pixel shader on slot 20 need 21 slots even though each
   stage alone needs fewer. Compaction would fix that. Task T-D2.

---

## 3A. The PES 2018 competitor APK, inspected as the texture reference

Downloaded for analysis only: `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`,
134,399,798 B, SHA-256 `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088`.
Not one byte of its application, guest executable or game data will enter this project.

### What it is, from its own strings

| Evidence | Reading |
|---|---|
| `E:/JOGOS XBOX 360/PES2018-Port-nr/runtime/thirdparty/SDL/src/gpu/vulkan/SDL_gpu_vulkan.c` | Its renderer is **SDL3 GPU**, not a hand-written Vulkan renderer like ours. |
| `xe::gpu::texture_util::…`, `xe::gpu::draw_util::…` | A Xenia-derived core, like ours, but a different renderer and a different texture path. |
| `libmain100.so` / `libmain105.so` | One library per title update, selected at start. |
| `adrenotools_open_libvulkan`, `NR_GPU_PROFILE`, `NR_PRESENT_MODE` | The same custom-driver loading and profile ideas we already have. |

### Its texture handling, as far as static inspection can prove

| Evidence | What it shows |
|---|---|
| `… BC na CPU %d, controles inteiros %d, bindless %d …` | A status line with a **BC-on-the-CPU** flag: a software decode exists and the run reports whether it took it. |
| `PES_NO_BC`, `NR_NO_BC`, `NR_LOG_BC` | BC can be turned off entirely, and its use logged. |
| `Vulkan %u.%u.%u; BC %d ASTC %d (HDR %d) ETC2 %d …` | It queries the BC, ASTC and ETC2 feature bits and logs them. |
| **No ASTC encoder, no ASTC format strings, no transcode tables** — `astc` occurs 8 times in the whole 120 MB library, only as a feature query, an extension name (`VK_EXT_texture_compression_astc_hdr`) and log text | **It does not convert BC to ASTC.** |
| `NR_BC1_16`, `NR_NO_565`, `NR_565_HIGH_X` | Options about 16-bit textures, which suggests BC1 may be decoded to a 16-bit format rather than RGBA8 when memory matters. |
| `NR_RGBA8_TARGETS`, `NR_TARGETS_16F`, `PES_NO_BC` | Render-target format options, separate from the texture question. |

**Conclusion, and its limit.** The reference implementation keeps the driver's own BC
sampling where the device reports it, and otherwise decodes BC **on the CPU to an
uncompressed format** — the same strategy as our `texture_cache.cpp` `DecodeInSoftware`.
It has **no BC-to-ASTC converter**, so extending our ASTC path to every vendor would not
reproduce it.

What static inspection cannot show: **which of the two branches its Adreno run took.**
Adreno reports BC support, so its default is most likely native BC sampling; but the APK
also has the CPU flag, and only a device log from that APK would settle it. That one
unknown is the whole difference between the two candidate reproductions below, and only
the owner's phone can decide it.

### The reproduction, in our engine

1. **Native BC first, always.** Where the driver reports the BC format as sampleable,
upload the guest bytes untouched. This includes Adreno: the blanket Adreno disable
(`pipeline.cpp:299-310`) becomes **opt-in**, not the default.
2. **CPU decode where the driver cannot sample.** Keep `vk::bc::Decompress` as the
fallback, exactly as the reference does.
3. **No new ASTC routes.** The Mali compatibility path stays as it ships today
(`PES17_MALI_COMPAT`, `auto` on Mali only), and ASTC remains a Mali-specific path with
its existing escape `off`.
4. **Keep the escape hatches.** `PES17_ADRENO_BC=all` restores today's software decode on
Snapdragon; `PES17_FORCE_BC_HW` keeps its meaning; `PES17_MALI_COMPAT=off` disables the
Mali path.
5. **Optional later, not part of the first change:** a 16-bit decode for BC1 that has no
1-bit alpha, mirroring `NR_BC1_16`. It must not touch a BC1 block that uses the
transparent index, or alpha semantics break.

## 4. Remaining tasks

Each task lists: objective, files, prerequisites, approach, deliverables, tests,
acceptance, evidence, risks and rollback, next task.

### T-G1 — Adopt the reference texture policy: native BC first, CPU decode as the fallback

Owner decision (2026-12-11, round 2): reproduce the competitor's working Adreno texture
handling rather than extend our ASTC transcode to every vendor. §3A records the evidence.

* **Objective:** sample BC natively wherever the driver reports the format as sampleable
  (including Adreno), and CPU-decode only where it does not, so a Snapdragon phone draws
  the same texture content the reference APK does.
* **Files:** `runtime/gpu/vulkan/pipeline.cpp` (`:299-312` Adreno disable, `:342-365`
  per-format BC queries, `:365-380` `Configure`), `texture_cache.cpp` (`DecodeInSoftware`
  `:126`, `AstcWanted` `:157`, `BcAsAstc` `:170`, `DecodeBc` `:190`),
  `bc_decoder.cpp` (`Decompress`, unchanged), `mali_compat.h/.cpp` (unchanged behaviour),
  `docs/switches.md`, `tests/bc_decoder_test.cpp`, `tests/mali_compat_test.cpp`.
* **Prerequisites:** none to start. Shipping needs the engine relink (T-P1).
* **Approach:**
  1. Invert the Adreno default: `enabled.textureCompressionBC` and `g.textureCompressionBC`
     stay as the driver reports them. The existing software decode becomes the
     `PES17_ADRENO_BC=all` (or `PES17_FORCE_BC_CPU=1`) opt-in instead of the default.
  2. Keep the per-format query result (`g.bcSampled[5]`): a format the driver does not
     sample still takes `Decompress`. That is the reference's "BC on the CPU" path.
  3. Leave `vk::mali::Configure` and the ASTC transcode exactly as they are. ASTC stays
     Mali-only; `PES17_MALI_COMPAT=off` still turns it off.
  4. Log both decisions in one line, so one device log answers which branch ran:
     `vulkan: BC sampling %s, BC1..5 per-format %d%d%d%d%d, BC decoded on the CPU %d`.
  5. Do not add a 16-bit BC1 option in this task. Note it as T-G2.
* **Deliverables:** the inverted default, the escape flag, the one-line diagnostic, the
  switch documentation, host test coverage of the decision helper.
* **Tests (workspace):** a pure helper that turns "reported BC support", "per-format
  answers" and "force flags" into "hardware or software per format" gets a host test;
  `bc-decoder` and `mali-compat` still pass; no Vulkan needed.
* **Acceptance:** on a device that reports BC, no texture is decoded in software unless a
  flag asks for it; on a device that does not, every BC texture still renders through the
  existing decode; the Mali ASTC path is unchanged; ASTC is never used outside it.
* **Evidence:** the new log line, `mali_compat_status.txt`, and a capture of one match on
  a Snapdragon phone.
* **Risks:** this reverses a workaround that was added because Snapdragon testers saw
  black BC1-with-1-bit-alpha surfaces. It may come back. Rollback is one flag
  (`PES17_ADRENO_BC=all`) and then one revert commit. **This is the task most likely to
  need a second iteration after the owner's device run.**
* **Next:** T-G2.

### T-G2 — Optional 16-bit BC1 decode (the reference's `NR_BC1_16` idea)

* **Objective:** cut the software-decode memory of BC1 in half where it is safe.
* **Files:** `bc_decoder.cpp` (`Decompress`), `texture_cache.cpp`, `texture_formats.h`.
* **Prerequisites:** T-G1, and one device run that shows software BC decode is in use.
* **Approach:** add an opt-in (`PES17_BC1_RGB565=1`) that decodes a BC1 block to RGB565
  **only** when the block never uses the transparent index; a block that does keeps the
  RGBA8 output. Do not touch BC4/BC5: they already decode to R8/RG8 (twice the guest
  size, not four times), and an ASTC or 16-bit form would break the two-channel normal
  map convention.
* **Deliverables:** the flag, the block classifier, a host test over transparent and
  opaque blocks.
* **Acceptance:** a BC1 texture with any transparent texel is unchanged; an opaque one
  halves in memory; channel values are within one 5/6-bit step.
* **Risk:** low, opt-in. Rollback: unset the flag.
* **Next:** none; do only if a device report asks for it.

### T-G3 — ETC2 fallback: investigation only

* **Objective:** establish whether an ETC2 texture path is worth building.
* **Files read:** `pipeline.cpp:323-360` (format queries), `texture_formats.cpp`,
  `bc_decoder.cpp`, `texture_cache.cpp`, `texture_store.cpp`.
* **Findings from the source:**
  * ASTC 4x4 is queried per format with the three features an upload needs
    (`pipeline.cpp:323-336`). There is **no** ETC2 query of the same kind.
  * `texture_formats.cpp` maps Xenos formats to BC, RGBA8, R8, RG8, and nothing else.
    There is **no** ETC2 decoder and no ETC2 upload path.
  * `presenter.cpp:2007-2009` logs `textureCompressionETC2` once, as a device feature.
    That line is the only ETC2 mention in the runtime. It proves detection, not support.
* **Conclusion:** ETC2 fallback does **not** exist. The earlier report is right to doubt
  it.
* **Is it appropriate?** Partly. ETC2 RGB is 8 bytes a 4x4 block (BC1's size, half of
  ASTC 4x4). A BC→ETC2 conversion is not a small change: ETC2 has no direct equivalent
  for BC1's two-colour-plus-transparency mode, and its alpha form (ETC2 RGBA) is 16
  bytes, no better than ASTC. The device that needs it is one with **neither** BC **nor**
  ASTC, which is rare on the phones this port targets.
* **Recommendation:** do not build a BC→ETC2 converter. Instead add an ETC2 sample
  *query* and log it beside ASTC, so a device report separates "no BC, no ASTC" from
  "no BC, ASTC". If such a device appears, the cheapest correct path is the existing
  RGBA8 decode, which already works everywhere.
* **Deliverables:** this finding in the handover; the query + log line is part of T-G1's
  work, not a separate change.
* **Tests:** host test that the logged capability string is what the settings page reads.
* **Acceptance:** nobody claims ETC2 fallback exists until a real decoder and upload path
  exist.

### T-D1 — Measure whether shaders need slots 16–31

* **Objective:** know, from a device, whether an older 16-slot driver loses draws.
* **Files:** `renderer_pipelines.cpp` (refusal already logs), `texture_cache.cpp`,
  `presenter.cpp` (report block), `docs/shader*`.
* **Prerequisites:** none for the log; a phone for the answer.
* **Approach:** the log line already prints the required slot count and the allowed
  count, first eight times. Add the highest slot index to the existing one-line report
  (`report:` block, `presenter.cpp`) so one run gives the worst case: max over vertex and
  pixel masks of `TextureSlotCount`. This is a read-only diagnostic.
* **Tests:** host test of the reporter's formatting, as other report fields have.
* **Acceptance:** one device log answers "max slot used = N" for a normal match.
* **Evidence:** `game.log` lines `renderer: shader needs …` and the report line.
* **Risk:** none; it changes no draw. **This task needs hardware to conclude.**

### T-D2 — Joint vertex/pixel slot compaction (only if T-D1 shows a need)

* **Objective:** let a shader whose highest slot is ≥ 16 run on a 16-slot driver by
  packing the two stages' slots into one small range.
* **Files:** `shader_translator.cpp` (declared bindings), `bindings.h`, `pipeline.cpp`
  (layout), `texture_cache.cpp` (set build), `renderer_draw.cpp` (`TextureSetFor`,
  `renderer_draw.cpp:330-341,1386-1393`), `renderer_pipelines.cpp` (key), `spirv.cpp`.
* **Prerequisites:** T-D1 result that a real shader needs the upper half.
* **Approach:** compute a per-pipeline remap table from the union of the two masks (in
  first-use order), emit bindings and descriptor writes in the compacted numbering,
  and put the table in the pipeline key so the persistent cache cannot mix two
  mappings. The 32-slot path stays for devices that report 32, because compaction costs
  a pipeline rebuild on every mask change otherwise.
* **Tests:** host test of the remap function (given two masks, the count and the
  permutation); a native build with the translator; device run-only for visuals.
* **Acceptance:** a 16-slot driver draws a scene whose worst mask needs 20 slots, and the
  32-slot devices produce byte-identical pipeline keys to today.
* **Risk:** high (shader correctness). Rollback: keep the current refusal behind the
  same compile-time path, and do not stop applying the old clamp.
* **Do not start** until T-D1 has an answer.

### T-F1 — Framebuffer and image-dimension validation

* **Objective:** make a size that cannot be allocated say so, and never silently change
  the internal resolution.
* **Findings from the source:**
  * The frame scale is already limited: `renderer.cpp:240-246` passes
    `maxImageDimension2D` into `vk::scale::Select`, and `scale_selection.h:84` lowers the
    request while `kTitleSurface * scale > limit`.
  * **Textures** are checked: `texture_cache.cpp:1063-1067` rejects a texture wider or
    taller than `maxImageDimension2D` and logs "larger than the device allows".
  * **Render targets are not checked.** `renderer_targets.cpp:84-147` creates the image
    and returns `false` on failure without naming the size, and `EnsureTarget` clamps to
    2048 wide and 4096 tall **in title pixels** before the scale multiplies it
    (`renderer_targets.cpp` around 479-490 per the earlier audit). At 1.5x a 3,328-row
    surface asks for 4,992 rows. Common parts report 8,192 or 16,384, so this is not the
    known black-scene cause, but it is an unchecked limit.
  * `maxFramebufferWidth`/`maxFramebufferHeight` are not read anywhere except the report
    line (`presenter.cpp:2010-2011`).
* **Approach:** add one checked helper: given a scaled extent, compare against
  `maxImageDimension2D` and the two framebuffer limits; log once per surface with its
  name, title size and scale; refuse the allocation with a named reason. Do not change
  the chosen internal resolution and do not substitute another scale.
* **Tests:** host test of the pure predicate at the matrix of scales (0.5–3.0) and limits
  (4096/8192/16384) already used for `scale-selection`; plus a `PES17_DUMP_TARGETS` run
  on a phone at 1.5x and 3x.
* **Acceptance:** no allocation failure is silent; a log names the surface and both
  numbers; a supported scale is unchanged.
* **Risk:** low (logging plus a refusal that today would fail anyway).

### T-S1 — Set-piece visibility: owner decision taken (manual toggle)

**Decision (2026-12-11):** the wheels appear from a manual in-match toggle the player taps
at a set piece. No engine signal is invented, and no screen-content guess is made. The
research below stays as the reason, and as the route if a real signal is ever derived.

* **Objective:** decide how the two wheels know a free kick or a corner is happening.
* **Findings:**
  * `runtime/game_phase.h:20-22` states it directly: "Set pieces and replays are not
    distinguishable by either: telling those apart needs deeper state than the flow name
    gives."
  * `docs/game-state-signals.md` records the same for possession and half-time, and that
    the title's client-state chain (`runtime/title.h`) is still all zeros.
  * The app's own stance switch (`Prefs.attackingLeft`, `PadStance`) is the player's
    choice, not a reading of the match.
* **Conclusion: there is no reliable runtime signal for a free kick or a corner today.**
  Any wheel shown on that basis would be guessing, which the request forbids.
* **Options for the owner** (see the open questions): a manual in-match toggle, a
  reverse-engineering pass to derive the title's set-piece state (needs the retail image
  and guest dumps; blocked in this workspace), or accepting the flow-level gate (wrong).
* **Deliverables:** this finding, and one chosen option before T-W1 starts.

### T-W1 and T-W2 — Free Kick Wheel and Corner Wheel

**Decisions (2026-12-11):** five sectors at 72° **in the new wheels only**; the Skill
Wheel keeps its four. The wheels are shown by a manual in-match toggle.

* **Objective:** two separate five-direction wheels, using the existing gesture and
  macro machinery.
* **Fifth direction, defined:** the existing four are right 0, up 1, left 2, down 3 at
  90° (`TrickWheel`). The new wheels use a second, separate gesture object with
  `SECTORS = 5`, `STEP = 72°`, sectors running anticlockwise from the right, a centre
  **hit area of zero**: a thumb inside the deadzone chooses nothing, exactly as today.
  The fifth sector is therefore the wedge centred on 144° (screen up-left). This is
  stated, not assumed; the editor lists the five in ring order so the player can see
  which is which.
* **Components that already exist and will be reused unchanged:**
  * Gesture: `TrickWheel` (`PadGestures.kt:510-539`) — hold 120 ms, 25 % deadzone,
    nearest axis. **It has four sectors, not five.** See the open questions.
  * Macro playback: `SkillPlayback`/`SkillMacro` (`SkillMacro.kt`), which compiles
    millisecond steps to whole frames at the run's own fps and holds exactly one macro.
  * Sequencing: `MacroSequencer` (FIFO, 50 ms gap) and `SwipeSequence.steps`
    (`PadGestures.kt:189-260`), which already builds `LB` lead → `LB + X` → clear at 50
    ms, and a 100 ms hold is a `holdMs` value inside the clamp 30–600 ms.
  * Cleanup: `releaseEverything`, `ComboHold.clear`, `Action.CANCEL`/pause/focus-loss
    paths, `GamepadInput.muteAll` at macro start.
  * Layout: `ControlLayout` format 10, `ControlElement` with `trickMoves`, editor pages
    in `ControlEditPanel.showSkillWheel`.
* **Design (pending the fifth-direction decision):**
  * One new `ControlKind` is **not** needed for playback; a wheel is a `ControlElement`
    with a wheel table, like `TRICK`. Reuse `trickMove(sector)` or add a parallel table
    that stores *actions* rather than catalogue indices.
  * Free Kick actions are compound pad states, not skills: `LB+X`, `LB+A`, `LB+B`,
    `LB+Y`, and `LB+RB` together, each held 100 ms after a 50 ms lead where the table
    says so. These are `SwipeAction` values, so `SwipeSequence` and the macro lock can
    both express them; the wheel only chooses which one to play.
  * Corner actions are single d-pad presses, 100 ms, released after — the same shape as
    the existing d-pad arm sends.
  * Visibility: a toggle control (reuse `ControlKind.LATCH` or a small new kind) that
    the player taps in match; it shows the wheel for a bounded time (a set-piece
    window, e.g. 12 s, refreshed by a second tap) and hides it again. The wheel's own
    visibility stays `ALWAYS` like `TRICK`, so the existing `shownIn` rules are not
    changed. No match-state read is added.
  * New `controls.json` version 11 with a migration that leaves version 10 layouts
    untouched and gives the new controls no stored actions.
* **Tests:** JVM tests for the direction table, the compiled frame sequence at
  30/35/40/45/50/55/60 fps, release-on-cancel, refusal to overlap a skill macro, the
  migration, and that an existing saved layout still loads with the same assignments.
* **Acceptance:** each direction sends exactly the documented pad state and ends with a
  clear step; an interrupted wheel leaves no button down; nothing about the existing
  Skill Wheel, its sectors or its saved layout changes.
* **Risk:** medium (input states can stick). Rollback: hide the two controls by default
  and keep version 10 as the reader's floor.

### T-L1 — Attacking button label (decided)

* **Exact location:** `ControlLayout.kt:1507-1508` places `mentality_atk` with
  `label = "ATTACK"` and `sub = "ATTACKING"`; `BuiltinLayout.kt:88` carries the same.
  `TouchOverlayView.drawMentality` (`:3300-3306`) draws **`element.sub`** (falling back
  to `label`), so the word on screen today is "↑ ATTACKING" / "↓ DEFENSE".
* **Change:** `sub = "ATTACK"`. Display only: `value = NativeBridge.UP` supplies the
  behaviour, and nothing reads `sub`.
* **Tests:** a layout test that `mentality_atk` shows "ATTACK", keeps `value == UP`, and
  that `labelFor` and the saved JSON keys are unchanged.

### T-L2 — The X / pass button name in Edit Controls (decided)

**Decision (2026-12-11):** change the name the **pass button (id `a`)** shows in Edit
Controls while PlayStation glyphs are on: `ControlLayout.labelFor` returns "CROSS" there
today. It must return "X". The B button's caption "CROSS" is **not** changed.

Note the consequence, to be checked on a device: in PlayStation mode the shoot button
still reads "SQUARE", and the pass button will read "X", which is the PlayStation
"cross" position — the same position "CROSS" named. This is a label change only.

* **Exact locations:**
  * The pad's pass button is id **`a`**, label "A", caption "PASS"
    (`ControlLayout.kt:1342`, `BuiltinLayout.kt:38`). The editor shows the selected
    control's name as `ControlLayout.labelFor(...)` (`ControlEditPanel.kt:1028,1349`)
    and its two editable fields as `element.label` and `element.sub`
    (`ControlEditPanel.kt:797-805`).
  * `labelFor` (`ControlLayout.kt:1675-1700`) returns **"CROSS"** for id `a` when the
    player has PlayStation glyphs on (`playStation`). This is the only place the pass
    button can read "CROSS".
  * Separately, id **`b`** carries the caption **"CROSS"** on the pad
    (`ControlLayout.kt:1343`) and is translated through `act_cross` ("Cross",
    `strings.xml:994`), and the X button's caption is "SHOOT".
* So "the X/pass button shows CROSS" is true for the **pass button under PlayStation
  glyphs**, and also true of the **B button's caption**. It is not true of the Xbox-mode
  X button. The owner must say which one is meant before any edit. See the open
  questions.
* **Whichever is chosen:** the change is a string only. No bit, role, id, JSON key or
  `value` changes.

### T-ST1 — Fresh-install startup and white-screen recovery

**Decisions taken in round 4 (owner, 2026-12-11):** Back may leave the installation screen,
and the screen gets a visible Exit button; the existing all-files permission button is
reused unchanged; a failed engine offers `Try again` and the log, and never gates the
installation menu; exiting before a valid game returns to the installation menu on the
next launch.

* **Objective:** a genuinely fresh installation opens the game-installation screen,
  always, with no blank or white screen, no second launch, and no reachable dead end —
  including when no permission is granted, no game file exists, or the engine cannot load.
* **Exact source files and components to inspect (all read for this plan):**

  | What | Where | What it does today |
  |---|---|---|
  | Launcher activity | `AndroidManifest.xml:141-152` | `MainActivity` holds the LAUNCHER filter; its theme comes from the application (`:55`, `Theme.PES17`, `windowBackground = @color/pes_page`). |
  | First-run redirect | `MainActivity.kt:104-115` | On a cold start with `!seenWelcome && gameDirectory.isEmpty()`: sets `seenWelcome = true`, starts `InstallActivity` with `EXTRA_REQUIRED`, finishes. It runs before `setContentView` and before the engine load — this part is right. |
  | Same rule in the shell | `HomeActivity.kt:70-77` | `HomeActivity` is `exported=false`, so runnable only from inside the app. |
  | The flag | `Prefs.kt:1066,1296` (key `seenWelcome`) | Written **before** the setup screen is known to have drawn. |
  | Engine load, launcher | `MainActivity.kt:297-303`, `NativeBridge.kt:40-95` | `ensureInitialized` runs **on the main thread inside `onCreate`**, before the first frame. Loads a 139 MB library and starts the runtime. |
  | Engine load, setup | `InstallActivity.prepareRuntime` (`:250-270`), `onRuntimeReady` (`:272`) | Loads on a background thread, page first; the Install button enables when ready. |
  | Early return | `MainActivity.refresh()` (`~:560`) | Returns before the automatic setup start when `!nativeReady`, so a failed engine load also stops the setup screen from opening on a later launch. |
  | Blocking scans | `refresh()` → `GameLocator.resolve`, `GameFolder.autoDetect` (`GameFolder.kt:67-97`), `GameSources.find` (`GameSources.kt:24-56`) | Run on the main thread in `onResume`; walk `/sdcard`, four roots, the SD card and up to two levels of subfolders, and sum folder sizes. |
  | Permission paths | `InstallActivity.requestAllFiles` (`:286`), `MainActivity.requestAccess` (`~:432`), `resumePendingFolder` (`~:459`), `FileBrowserActivity.kt:128` | Requested only from a button or after a folder pick. A denial returns with no message; `pendingFolder` stays set. |
  | Theme application | `WrapperTheme.apply` (`MainActivity.kt:99`, `InstallActivity.kt:126`) | Called before `setContentView`, so the palette is right; the window shows only its background until the first frame. |
  | Process start | `PES17Application.onCreate`, `Trail` | Sets the locale, installs the crash trail. No views. |

* **The causes a white or blank screen can come from, each from the code above:**
  1. **The engine is initialised on the main thread in the launcher path**
     (`MainActivity.kt:301`). Until it returns, nothing is drawn; the window shows its
     background only. `MainActivity.kt:96-103` records that this was the old solid white
     screen. A fresh install skips it, but the second launch, and every launch by an
     existing user, still pays it.
  2. **The launcher finishes before the setup window has drawn.** `finish()` immediately
     after `startActivity` leaves a transition with no content on screen.
  3. **`seenWelcome` is written by the launcher, not by the setup screen.** A crash or a
     process death on the setup screen leaves the flag set, so the next launch skips setup
     permanently.
  4. **The setup screen is gated on the engine.** On that later launch the launcher's
     `refresh()` returns at `!nativeReady` before it can start `InstallActivity`, so a
     phone whose engine will not load never reaches the installation menu.
  5. **Blocking scans in `refresh()`** delay the first frame on a phone with many files.
  6. **A denial is silent.** No permission is requested at start-up, so the first screen
     appears, but denying the all-files prompt leaves no explanation and no visible retry
     until the player finds the button again.
  7. **Any exception before `setContentView`** ends the only screen that exists, because the
     launcher has already finished.
* **Prerequisites:** none. App-only; no engine and no checkpoint change. Independent of
  every graphics task.
* **Dependencies:** must land **before T-P1 stage 1** (the first packaging step) and long
  before T-P1 stage 2. It shares `MainActivity` with nothing else, so it can run beside
  T-L1/T-L2/T-W1/T-W2.
* **Approach (no delays, no permanent splash, no cosmetic overlay):**
  1. **Make the destination a pure rule.** Add `Startup.kt` with
     `Startup.destination(coldStart, gameInstalled, engineReady)` returning
     `SETUP_REQUIRED` or `LAUNCHER`. `MainActivity`, `HomeActivity` and the tests then read
     one function, and no persisted flag can send a phone without an installation to the
     launcher.
  2. **Decide the destination before anything slow.** In `onCreate`, after the theme and
     `Prefs`, evaluate the rule and start the setup screen **before** inflating the
     launcher or touching the engine. This keeps cause 1 and cause 2 out of the fresh
     path by construction.
  3. **Stop the flag routing anything.** `seenWelcome` is no longer read to choose a
     screen and no longer written by the launcher; the key stays readable so an older
     preference is harmless. A launch that never showed setup therefore cannot lock the
     app out of it (cause 3).
  4. **Let the setup screen work with no engine.** It already loads the library in the
     background. The change is that the launcher's automatic setup start does not depend
     on `nativeReady`: when no game is installed and the engine cannot load, the setup
     screen still opens and says the engine did not start (cause 4).
  5. **Draw the launcher, then load.** For the normal launcher path, call
     `ensureInitialized` on a background thread and enable KICK OFF when it answers. The
     screen is usable at once, and a slow or failing load shows a status line instead of a
     blank window (cause 1 for existing users).
  6. **Move the scans off the main thread.** `GameSources.find`, `GameFolder.autoDetect`
     and the size sums run on a background thread; the launcher shows a short "looking for
     the game" state and refreshes when the answer arrives (cause 5).
  7. **Give every startup outcome a visible state.** Plain text plus a button, in every
     supported language: `looking for the game`, `no game found — choose a folder`, `game
     found but its files are wrong`, `reading the folder is blocked — allow access`, `the
     engine did not start — see the log`, `preparing`. No state is a bare empty page.
  8. **Reuse the existing permission button; add no second one.** The screen already has
     `all_files` (`activity_install.xml:254-261`, label `@string/allow_all_files` =
     "Allow access to all files", full width, 46 dp minimum, hidden while access is
     granted). Its listener `InstallActivity.requestAllFiles` (`:286-306`) already opens
     the per-app all-files screen, then the global one, then the legacy runtime prompt;
     `onResume` → `updateAllFiles` (`:308-312`) already refreshes its visibility. **The
     audit found no defect that needs a change to the button itself.** The only additions
     are around it: one explanation line shown when the player returns with access still
     denied (a remembered `permissionAsked` flag), the button left in place for a retry,
     and the chosen source kept. No permission prompt is triggered on entry, and the
     button's label, position, style and behaviour stay exactly as they ship.
  9. **Exit, and Back, both leave cleanly.** Add one `exit` button to the header band, and
     route Back and Exit through the same function:
     * no work running and no source chosen → leave at once (Back still calls
       `finishAffinity` as today when `required`);
     * a source is chosen but not yet installed, or an install or copy is running → a
       confirmation that names what is lost, with `Stay` as the default button and `Exit`
       as the explicit one. Exiting a running install cancels it with the existing
       `nativeCancelInstall` and closes the copy stream, exactly as the present `cancel`
       button does.
     See the placement, style, localization and accessibility criteria below.
 10. **Preserve the choices.** The chosen source is stored in a new preference
     (`installSource`) as soon as it is chosen and cleared after a successful install, so a
     process death, a language change or an Exit does not lose it; `pendingFolder` already
     covers the access case. Restore it in `onCreate` after `savedInstanceState`.
 11. **Route on the installation, not on a flag.** The destination rule becomes
     `installed ? LAUNCHER : SETUP_REQUIRED`. `seenWelcome` stops routing anything; the key
     stays readable so an older build's preference is harmless. This is what makes
     "exited before installing → next launch returns to the installation menu" true in
     every case, including a crash.
 12. **The engine failure state.** The page stays usable. `progress_text` already carries
     `runtime_did_not_start`; add next to it a `Try again` button (calls `prepareRuntime`
     again, guarded against a second thread) and a `View log` button (the existing
     `LogUi`). `begin` stays disabled until the engine is ready, and every other control —
     language, both pickers, the permission button, Exit — works regardless.
 13. **Preserve existing users.** `installed` true → no setup screen, no change to
     auto-launch, quick-graphics relaunch or quit latches.
 14. **Catch the last case.** Wrap the launcher's own setup in a guard that shows the
     error screen (title, message, log button) rather than letting the only screen finish
     (cause 7).
* **Deliverables:** `Startup.kt` and its tests; the `MainActivity`/`HomeActivity`/
  `InstallActivity` changes above; one `exit` view in `view_back_bar.xml` (hidden by
  default); the `installSource` preference; the `Try again` and `View log` controls on the
  failure state; new strings (confirmation, denial explanation, `Try again`) in all ten
  locales through `tools/i18n`; a short comment in each touched place saying why it is
  ordered that way.
* **Automated tests (JVM, `app/src/test`; the project has no `androidTest` set):**
  * `StartupTest`: the matrix of `coldStart x gameInstalled x engineReady`, including an
    engine that cannot load (must still be `SETUP_REQUIRED`), `hasDirectory` true but not
    installed, and a warm start after a successful install (must be `LAUNCHER`).
  * A test that no stored flag can send an uninstalled phone to the launcher.
  * `IntegrityGate`-style pure test for the exit decision: `(running, copying, hasSource)`
    → `LEAVE` or `CONFIRM`, so the confirmation rule is checked without Android.
  * A pure test that a chosen source survives an Exit write and is cleared only by a
    successful install.
  * `GameLocator`/`GameSources` tests unchanged, plus one that an empty result yields
    `SETUP_REQUIRED`, not a blank state.
* **Fresh-install acceptance criteria (all marked pending until you run them):**

  | # | Scenario | Passes when |
  |---|---|---|
  | 1 | Fresh install, no permissions granted | The installation screen is visible within 2 s of the icon tap, with the language row, the two source cards, the existing all-files button and the Exit button; **no Android permission prompt appears on entry**; no white or blank frame after the first window. |
  | 2 | Existing permission button opens Android settings | Tapping `Allow access to all files` opens the app's all-files access settings screen (the same button, same label and same place as before); no new permission button exists. |
  | 3 | Permission granted, and permission denied | Granted: returning shows the button gone (`updateAllFiles`), and the chosen folder becomes the source with no relaunch. Denied: a plain explanation is shown, the button is still there, and the chosen source is still shown. |
  | 4 | Retry after a denial | The player can tap the same button again, allow access, and finish the install without restarting the app or reselecting the folder. |
  | 5 | Exit button and Android Back | Both are visible and behave the same. Idle with nothing chosen: Back leaves the app. With a source or an install in progress: a confirmation appears, `Stay` is the default, `Exit` really closes the app, and a cancelled install stops the copy. |
  | 6 | Reopening after exiting without a valid game | The next launch opens the installation menu directly, not the launcher and not a blank screen. |
  | 7 | Preservation of pending state | After an Exit, a language change or a process kill, the chosen source and the pending access folder are still there, and Install is ready without reselecting. |
  | 8 | Startup when the native engine fails | The installation screen still opens and stays usable: language, both pickers, the permission button, `Try again`, `View log` and Exit all work; only Install is disabled, with the engine's own message. |
  | 9 | Retry and diagnostic log access | `Try again` re-runs the engine start once, `View log` opens the existing log screen, and the failure is written to `last-crash-launcher.txt` / `logcat` so it can be reported. |

* **Exit button criteria (part of scenarios 5-7):**

  | Aspect | Criterion |
  |---|---|
  | Placement | In the top band, beside the Back arrow, at the end of that row (`view_back_bar` gains one `exit` view, `visibility="gone"`, shown only by the installation screen). It does not move or resize the Back arrow, the title, or any card. |
  | Styling | The same text-button style and colour the header band already uses (`?attr/pesText` on the band, no new drawable, no new colour). No new icon is required. |
  | Localization | The label reuses the existing translated `@string/quit` (`"Exit"`, present in all ten locales) and the confirmation reuses a new string translated in all ten, added through `tools/i18n`. |
  | Accessibility | Minimum touch target 48 dp, a content description that reads `Exit`, focus order after the Back arrow, and the confirmation dialog modal with `Stay` as the default action. TalkBack must announce the button by name. |
  | Behaviour | One function serves Exit and Back. Exiting stops any running install or copy first (`nativeCancelInstall`, copy stream closed), writes nothing over the saved source, and closes the app cleanly: no process left in the launcher, no notification left behind. |

* **Evidence needed:** a screen recording of the first launch from a clean install (scenario
  1), the all-files settings screen opened from the existing button (scenario 2), the
  denial and retry flow (scenarios 3-4), the Exit confirmation (scenario 5), a relaunch
after exiting before install (scenario 6), the engine-failure state with `Try again` and
`View log` (scenarios 8-9), a screenshot of each visible state, `boot-trail-launcher.txt`,
`last-crash-launcher.txt`, `logcat`, and a TalkBack pass over the header band.
* **Risks:** `MainActivity.onCreate` is the app's most sensitive ordering. Moving the
  engine load off the main thread must not let a button be pressed before the engine is
  ready — the button stays disabled until the same handshake the setup screen uses.
  Rollback: revert the `MainActivity`/`InstallActivity` hunks; `Startup.kt` and its tests
  are additive and can stay.
* **Next:** T-P1 stage 1 (package the app-only work with the checkpoint engine).

### T-P1 — Package, then rebuild the engine last (final phase)

* **Objective:** deliver each stage as an APK, and make the one engine rebuild at the end.
* **Prerequisites:** the app-only tasks (T-ST1, T-L1, T-L2, T-W1, T-W2) need no engine at
  all. T-ST1 must be finished before stage 1, because it is the first screen the owner
  judges a build from.
* **Approach, stage 1 (no native change):** assemble the APK with
  `-PprebuiltNative` against `engine/libpes17.so` (`b9b8c1c0…`) from the recovered
  checkpoint. Record the APK's name, bytes and SHA-256, and confirm the packaged engine
  hash equals the checkpoint file.
* **Approach, stage 2 (native change):** restore the checkpoint's `ppc/` and
  `libppc_recomp.a` into a build directory for this chat's path; compile only the runtime
  units that changed (`pipeline.cpp`, `texture_cache.cpp`, `renderer_targets.cpp` for
  T-G1/T-F1); link against the existing `libppc_recomp.a`; strip; package. Record every
  reused artifact and every newly compiled unit in `PROJECT_HANDOFF.md`.
* **Deliverables:** the APK of each stage, its hash, and the reuse record.
* **Tests:** `readelf` on every packaged library, hash comparison packaged vs built,
  `unzip -l` for the ABI set, the app unit tests, and the host test suite.
* **Acceptance:** every packaged library hashes to a built file; no guest source is
  recompiled; the engine reports the same device name and the new log lines.
* **Evidence:** the hash table in the handover.
* **Risk:** a link with mixed old and new objects. Rollback: repackage the checkpoint
  engine.
* **Next:** real-device testing by the owner.

---

## 5. Tests

### 5.1 Possible in this workspace (no hardware)

| What | How |
|---|---|
| Pure descriptor rules | `g++ -std=c++17 -I runtime tests/descriptor_limits_test.cpp` — **done this round, passes** |
| All native tests | needs `cmake`/`ninja`/`ctest`, which this machine lacks; the checkpoint's 34 binaries can be run if `ctest` is installed |
| BC/ASTC rules, Mali decision | `mali-compat`, `bc-decoder`, `astc-layout` host tests after T-G1 |
| Scale/limit predicate | `scale-selection` host test after T-F1 |
| Kotlin layout, wheel, macro, labels | `./gradlew :app:testDebugUnitTest` (needs JDK 17 and the Android SDK, which this machine lacks) |
| APK structure, ABI, ELF, packaged hashes | `unzip`, `readelf`, `sha256sum` — **done this round** |
| Startup destination rules (T-ST1) | `StartupTest` in `app/src/test` — pure inputs, no Android |
| First-launch navigation itself | **not automatable here**: the project has no `androidTest` set, so this stays a device test |

### 5.2 Needs hardware (owner)

T-ST1's nine first-launch scenarios (clean install, the all-files settings screen, denial
and retry, Exit and Back, relaunch after exiting, engine failure with `Try again`), the
free-kick and corner input recognition, wheel visibility against real set pieces, macro
timing, descriptor-slot behaviour on a 16-slot driver, BC/ASTC route on Adreno, Mali,
PowerVR and Xclipse, framebuffer limit at 1.5x and 3x, and every visual result.

---

## 6. Order of work, parallel and sequential

All owner decisions are in, so the order is now fixed:

1. **First, no engine needed:** T-ST1 (fresh-install startup, above), then T-L1, T-L2,
   then T-W1/T-W2 with the manual toggle, then one APK (T-P1 stage 1) for the owner to try
   the first launch, the wheels and the labels.
2. **In parallel with step 1, host-only:** T-G3 note, T-D1's report line, T-F1's checked
   helper and its host test.
3. **Then:** T-G1 (native default change), built together with T-F1 in T-P1 stage 2.
4. **Then:** T-D2, only if the stage-2 log shows a shader needing 16+ slots.
5. **Optional:** T-G2, only if a device report asks for the 16-bit BC1 saving.
6. **Then, app-side and engine-free:** the vendor backends of §9 — T-DRV0 (one interface,
   Adreno unchanged), then T-M1/T-M2 and T-X1 in parallel, then T-DRV3 and T-DRV4. None of
   these changes a native driver binary and none invalidates the engine build. T-DRV6
   (post-crash revert prompt) and T-DRV7 (curated source list) come from §10.6.
7. **Last:** T-P1 stage 2's APK, then the owner's device runs (T-DRV5).

Tasks that may run at the same time: T-ST1 + T-L1 + T-L2 + T-W1 + T-W2 (different files
from T-F1/T-G1). Must be sequential: T-ST1 before the first APK is packaged (it is the
screen the owner will judge the build from), T-W1 before T-W2 (the second reuses the
first's wheel type), T-G1 before T-P1 stage 2, T-D1 before T-D2.

---

## 7. Decisions taken by the owner (2026-12-11, round 2)

1. **Fifth direction:** add a fifth sector (5 × 72°) to the two new wheels only. The
   Skill Wheel keeps its four.
2. **Set-piece visibility:** a manual in-match toggle. No engine signal is invented.
3. **"CROSS" → "X":** the pass button (id `a`) in Edit Controls, PlayStation glyph mode
   only.
4. **Attacking label:** the caption becomes "ATTACK", so the pad reads "↑ ATTACK".
5. **BC texture handling:** reproduce the PES 2018 reference's approach. Inspection
   showed native BC sampling plus a CPU decode, and **no ASTC transcode** anywhere
   outside its own paths. Our plan therefore keeps ASTC Mali-only and makes native BC the
   default on Adreno, with the software decode as the escape.
6. **Back and Exit (round 4):** Back may leave the installation screen, the screen gets a
   visible Exit button in the header band, a confirmation guards an active install or an
   unsaved source, and exiting before a valid game returns to the installation menu next
   time.
7. **Permission (round 4):** reuse the existing `all_files` button unchanged; no prompt on
   entry; a denial is explained and the button stays for a retry.
8. **Engine failure (round 4):** `Try again` and `View log` on the installation screen, and
   no installation-menu navigation depends on the engine.
9. **Engine rebuild is the final phase.** Every app-only task ships first through
   `-PprebuiltNative` with the checkpoint engine; the native changes (T-G1, T-F1) are
   built last, from the checkpoint's `libppc_recomp.a`.

### Still open

* The competitor APK does not show, statically, which branch its Adreno run took. The
  owner's Snapdragon test decides whether the new default is right (T-G1 risk).
* The set-piece wheel's real input timings need in-game tuning after the first build.

---

## 8. Investigation — dedicated Mali, PowerVR and Xclipse driver backends (2026-12-11)

Planning only. No driver-loading code was added, no native file was changed, no engine was
rebuilt and no driver binary was packaged. Every claim below is marked **verified** (read
in a file, a release note, a source tree, or this workspace's own APK), **hypothesis**
(consistent with the evidence but not shown), or **device unknown**.

### 8.1 What v70 actually does today (source + static APK evidence)

**Verified, from the source:**

| Fact | Where |
|---|---|
| One backend is chosen in `android::driver::Open`: `kAdrenotools`, then `kIcd` (plain `dlopen`), then `kSystem` | `runtime/android/driver.cpp` |
| Adrenotools is called as a *loader replacement*: `adrenotools_open_libvulkan(..., ADRENOTOOLS_DRIVER_CUSTOM | ADRENOTOOLS_DRIVER_FILE_REDIRECT, temp, nativeLib, driverDir, libraryName, redirect, nullptr)` | same file |
| The driver library and the hooks are located by path; a missing hook is logged, not hidden | `HaveHooks`, `Open` |
| The entry point is negotiated: `vk_icdGetInstanceProcAddr` → `vkGetInstanceProcAddr` → `HMI` (Android Vulkan HAL) | `EntryPoint` |
| After a load failure the run always continues on the system loader; the selection stays in settings | `FallBackToSystem` |
| The app knows four GPU families (`ADRENO 0x5143`, `MALI 0x13B5`, `POWERVR 0x1010`, `XCLIPSE 0x1002` by name) | `DriverVendor.kt` |
| The Drivers page has sections for **ADRENO and MALI only**; a recognized family with no section leaves both usable rather than locking the page | `DriverSections.SECTIONS`, `enabled()` |
| Package checks are vendor-neutral: ARM64 ELF, shared object, not glibc, `DT_NEEDED` against a platform list, 16 KB `p_align`, one Vulkan entry point, declared GPU ids/families/Vulkan level/extensions | `DriverPackage.kt`, `DriverInspection.kt`, `DriverVerdict.kt` |
| A Mali package may be seeded from `assets/drivers/mali/*.zip`, never selected automatically | `BundledDriver.kt` |
| The native libraries are extracted, which adrenotools requires | `useLegacyPackaging = true`, `extractNativeLibs="true"` |

**Verified, from the v70 APK itself** (`unzip -l`, hashes recorded in the handover):

* `lib/arm64-v8a/`: `libpes17.so`, `libc++_shared.so`, `libarchive-jni.so`,
  `libhook_impl.so`, `libmain_hook.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`.
* `assets/`: `gpu_profiles.json`, `licences.txt`, `shader_cache.bin`. **No `assets/drivers/`.**

So the loader that Turnip uses is generic in mechanism but the *support* is not: the same
`Select()`/`Open()` pair is asked to load any family's package, and only the Adreno case
has been exercised. Mali has partial policy (Midgard refusal, `/dev/mali0` probe) and no
dedicated rules; PowerVR and Xclipse have recognition only.

### 8.2 Mali (ARM)

**Verified packages.** Two independent families of Android Mali Vulkan drivers exist as
importable packages, both built against Arm's proprietary `mali_kbase` kernel interface
(`/dev/mali0`) rather than upstream `panfrost`/`panthor`:

| Package | Generations | Format | Notes |
|---|---|---|---|
| `zenithblue-oss/panvk-kbase-android` v26.3.1 (Mesa 26.3-devel) | v6/v7 Bifrost, v9 Valhall, v10–v14 CSF | `.adpkg.zip` + launcher-specific zips | One `libvulkan_panfrost.so`; repo states API 1.4.363 and "not Khronos conformant"; tested G72, G52, G57, G78, G710, G615, G720, G925 |
| `JimVulkan/mali-panvk` r10 (Mesa 27-devel) | G31/G51/G52/G71/G72/G76, G57/G68/G77/G78, G610/G710/G615/G715/G720/G925 | driver zip | G610/G710/G715 untested by its author |
| `bmdhacks/malisx2` | v7/v9/v10/v11/v12 | `libvulkan_malisx2.so` | Independent implementation, not Mesa-derived; used by ARMSX2 |

Only **Mali-G610** has a Khronos-conformant PanVK submission. Every other Android Mali
package is explicitly non-conformant.

**Verified loading mechanism.** These packages are loaded by the *same* mechanism v70
already has: the app opens the platform `libvulkan.so` inside a private linker namespace
and substitutes the vendor HAL with the app-private library. `libadrenotools`' author says
it "should work with Mali already", and Dolphin and PPSSPP merged Mali support that uses
it. The driver name must look like a Vulkan HAL (`…vulkan.…so`), because the hook rewrites
only names containing `vulkan.`. That is why the packs ship `libvulkan_panfrost.so` and
not `libGLES_mali.so`.

**Verified blockers and limits.**

* Stock `libGLES_mali.so` / `vulkan.<soc>.so` blobs cannot be side-loaded from app storage:
  their `DT_NEEDED` (`libgralloctypes`, `libion_*`, `libhidlbase`, vendor mapper) lives in
  the vendor namespace, and replacing them needs root or a ROM.
* Presentation needs the device's gralloc mapper. PanVK-kbase hit
  `VK_ERROR_INVALID_EXTERNAL_HANDLE` and SELinux-denied mapper paths on stock ROMs; the
  JimVulkan port imports through `libui`'s `GraphicBufferMapper` and falls back to reading
  the native handle directly.
* Valhall v9 drivers report **Vulkan 1.1**, while this project already needs 1.3 features
  on some paths; v14 (G1-Ultra) failed `vkCreateDevice` in the pack's own report.
* Kernel/driver coupling: a DDK mismatch shows up as ioctl errors, not a clean refusal.
* `/dev/mali0` is usually **not** readable by an app. v70 already treats that as
  information, not a verdict, which is correct.

**Mali-G52 specifically.** Both PanVK-kbase (v7 Bifrost) and `LukeValen/panvk-mali-g52`
target it, and G52 is in the tested list of the former. That is a package claim, not a
device result here: **device unknown**.

**Conclusion.** A dedicated Mali backend is required and is feasible — but its loader is
the existing adrenotools path. The backend's job is Mali **policy**: a GPU-id/generation
allowlist, a Vulkan-level floor, a gralloc/`libui` dependency check, a name requirement
(`…vulkan….so`), a Midgard refusal and an honest "unverified on this phone" state.

### 8.3 PowerVR (Imagination)

> **Correction, same day:** the statement below that no public package exists is
> **wrong**. `JimVulkan/img-pvr` v1.0.0 (27 October 2026) publishes an arm64 and an armv7
> zip with `meta.json` and `libvulkan_powervr.so`. See §10.4. The kernel point stands:
> that port targets DDK 1.11 on `/dev/dri/renderD128`, not `drm/imagination`.

**Verified.** Mesa has a Vulkan driver named `pvr`, but it is bound to the upstream Linux
`drm/imagination` kernel interface and to specific BVNCs (AXE-1-16M `33.15.11.3`;
BXM-4-64 and BXS-4-64). Android phones with PowerVR use the proprietary `pvrsrvkm`
kernel module instead, so upstream Mesa `pvr` is not a drop-in. Android's own driver is the
vendor HAL at `/vendor/lib64/hw/vulkan.<platform>.so` (for example `vulkan.sp9863a.so`),
with GLES libraries `libGLESv2_powervr.so`, `libEGL_powervr.so` and dependencies such as
`libsrv_um.so`, `libusc.so`, `libufwriter.so`.

**Verified absence.** No public, portable PowerVR Android Vulkan driver package exists.
Imagination's SDK explicitly does not ship GL/ES or Vulkan system libraries; proprietary
DDKs go to IP licensees. The only working non-root route found is a `libhybris` bridge in a
Linux chroot that drives the *stock* vendor HAL — not an app-side driver package, and not
something this app can ship.

**Conclusion.** No dedicated PowerVR backend can be built from verified components today.
The correct behaviour is what v70 already does: recognize the family (`0x1010`), have no
PowerVR section, and refuse a PowerVR package instead of loading it. This is a documented
limitation, not a missing feature to fake. A PowerVR section must not appear until a real
package exists.

### 8.4 Samsung Xclipse (AMD RDNA)

**Verified.** Xclipse 920 is RDNA 2 (Exynos 2200), Xclipse 940 and 950 are RDNA 3 (Exynos
2400, 2500). Samsung ships a proprietary Vulkan HAL: `/vendor/lib64/hw/vulkan.samsung.so`,
discovered by the system loader (`ro.hardware.vulkan=samsung`); `libvulkan.so` is the
platform loader. Device probes report Vulkan **1.3.279** with vendor id `0x1002` and device
ids `0x73A0` (920), `0x02600200` (940), `0x03600200` (950).

**Verified alternative.** `JimVulkan/radv-xclipse` v1.9.0 ships Android driver zips for
apps that import custom Vulkan drivers, with tested support for 920, 940 and 950; a second
project reports 940 on a retail S24 FE. These are ports of Mesa RADV to Samsung's
`sgpu` kernel interface, not desktop RADV.

**Verified limits.** Android 14+ and host-app support are required. Xclipse firmware and
kernel reject some packets RADV uses, so the port translates task shaders; Samsung tiled
layouts need a linear-layout workaround for swapchains. The project warns that a kernel GPU
hang can **reboot the phone**. Samsung does not support or authorize third-party ICDs.

**Conclusion.** A dedicated Xclipse backend is technically feasible through the same
custom-driver package mechanism plus RADV. It is the riskiest of the three: the failure
mode is a device reboot, not an app crash. It must therefore ship behind an explicit
warning, a device-id allowlist and a one-tap reset.

### 8.5 Comparison

| GPU family | Available driver packages | Dedicated backend required | Loading mechanism | Required libraries | Feasibility | Remaining limitations |
|---|---|---|---|---|---|---|
| **Adreno** | Mesa Turnip, imported `.adpkg.zip`; integrated and shipped in v70 | **Already exists** (`kAdrenotools`, `kIcd`, `kSystem`) | Platform loader opened in a private namespace; vendor HAL substituted by `android_dlopen_ext` hook; direct ICD and system fallbacks | `libmain_hook.so`, `libhook_impl.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, `libadrenotools`; driver's own `libvulkan_freedreno.so` | **Working in code and APK**; no device run here | Turnip build quality per GPU; device behaviour pending |
| **Mali** | PanVK-kbase packs (zenithblue v26.3.1, JimVulkan r10), `malisx2` — non-conformant except G610 | **Yes** — same loader, new Mali policy/preflight | Same adrenotools HAL substitution; the library must be named `…vulkan….so`; plain ICD only if it carries Android WSI | The four hook libraries + `libvulkan_panfrost.so` / `libvulkan_malisx2.so`; `libui`/gralloc mapper or native-handle import; kbase `/dev/mali0` | **Feasible for v6–v14 with an allowlist**; untested here | gralloc/SELinux per device; Vulkan 1.1 on v9; DDK/kbase coupling; non-conformant |
| **PowerVR** | **None public.** Mesa `pvr` needs `drm/imagination`, Android uses `pvrsrvkm`; SDK ships no Vulkan libraries | **No backend** — recognition and refusal only | Vendor HAL only, system-discovered; not app-loadable | Would need `libsrv_um`, `libusc`, `libufwriter`, vendor mapper in the vendor namespace | **Not feasible today** | No package to ship; kernel ABI coupling; libhybris bridge is a chroot, not an app |
| **Xclipse** | `JimVulkan/radv-xclipse` v1.9.0 (920/940/950); a second 940 port | **Yes** — new `kXclipse` policy over the same loader | Same custom-driver zip loading; RADV built against Samsung `sgpu` | The four hook libraries + the RADV library named by the package's `meta.json` (exact name not verified here); RADV's own deps | **Technically feasible, high risk** | Android 14+; GPU hang can reboot; tiled-layout WSI workaround; unsupported by Samsung |

### 8.6 What stays unproven

* No package was downloaded into the repository, and no driver binary was inspected here.
* No phone, tablet or emulator exists in this workspace. Every statement about a real
  device is **device unknown** and must be marked *Pending user testing*.
* The exact `DT_NEEDED` set of any PanVK or RADV release is not verified; it must be read at
  import time by `DriverInspection` before a package is offered.
* Whether Android's loader caps a 1.4 ICD to the platform's Vulkan level is a hypothesis.
* Whether a Mali pack works on any specific G52 phone with its stock gralloc is unknown.

---

## 9. Tasks — vendor backends (investigation complete, implementation not started)

Order: T-DRV0 first, then T-M1/T-M2 (can run in parallel with T-X1), then T-DRV3, T-DRV4.
Nothing here changes the engine, and the engine rebuild (T-P1 stage 2) stays the last
phase, after all of these.

### T-DRV0 — One driver-manager interface, four policies

* **Objective:** put the vendor decision behind one interface without changing behaviour:
  `DriverBackend` = `{ id, family, canImport, vet, preflight, open }`. Adreno becomes
  `AdrenoBackend` around today's exact calls; Mali, PowerVR and Xclipse get their own
  classes. `driver.cpp` keeps one `Open()` but asks the backend for its post-load checks.
* **Constraint:** the Adreno path, Turnip packages, selection format, status record and
  fallback must behave exactly as in v70. No new driver is packaged.
* **Acceptance:** all existing unit tests pass unchanged; the v70 Adreno flow produces the
  same status record and the same log lines; a source diff shows no change to
  `adrenotools_open_libvulkan` arguments; `./gradlew :app:testDebugUnitTest` green.
* **Evidence:** test output and the diff.
* **Risk:** a refactor that quietly changes the Adreno open flags. Rollback: revert the
  interface files; the native path is untouched.

### T-M1 — Mali backend: policy, preflight and load

* **Objective:** a Mali package can be imported, validated, selected and loaded through the
  existing loader, with Mali-specific rules instead of Adreno's assumptions.
* **Rules:** require a `libvulkan*.so` name; allowlist GPU ids/generations from the
  package's `compatibility` block; refuse Midgard unless declared; require the declared
  Vulkan level to be ≤ the platform level; require `DT_NEEDED` to be satisfiable
  (`libui`, `libc`, `libdl`, `liblog`, `libm`, `libnativewindow`, `libc++_shared`);
  require 16 KB `p_align`; log `/dev/mali0` state as information only.
* **Acceptance:** a real PanVK package passes `DriverInspection` and is listed as
  *unverified*; a GLES-only `libGLES_mali.so` is refused with a named reason; a G52 phone
  without `/dev/mali0` access still reaches selection; a failed load falls back to system.
* **Tests:** JVM tests for the rules; one `.adpkg.zip` fixture (metadata only, no binary in
  the repo) for the parser.
* **Device:** a Mali-G52 phone with the imported package; **Pending user testing**.
* **Rollback:** remove the Mali backend registration; Adreno is unaffected.

### T-M2 — Mali package compatibility and honest status

* **Objective:** the row says which Mali generation and Vulkan level a package needs, what
  it will use, and that it is non-conformant.
* **Acceptance:** for a G78/v10 pack and a G52/v7 pack the page shows the generation, the
  Vulkan level and "not tested on this phone"; no text promises conformance; a refused
  package names the exact reason.
* **Risk:** claiming support from a package's family string alone. The GPU id check stays
  mandatory when the package declares ids.

### T-PV1 — PowerVR: explicit non-support, no loader

> **Revised by §10.6:** a public package now exists but is tested on one GPU (GE8320,
> DDK 1.11). The task becomes recognition plus a refused-by-default PowerVR row; it does
> not become a loader until a device test passes.

* **Objective:** keep recognition (`0x1010`), keep the absence of a PowerVR section, and
  record the reason in the page and the docs. Refuse any PowerVR package with a named
  reason (`NO_DRIVER_AVAILABLE`) instead of trying `dlopen`.
* **Acceptance:** importing a PowerVR-named package is refused visibly; no PowerVR code
  path calls `adrenotools_open_libvulkan`; the docs state the Mesa/`drm/imagination` and
  `pvrsrvkm` mismatch.
* **Explicitly out of scope:** root/ROM replacement and the libhybris chroot bridge.

### T-X1 — Xclipse backend (RADV), gated and warned

* **Objective:** import and load an Xclipse RADV package on Exynos phones, behind an
  explicit warning that a GPU hang can reboot the device.
* **Rules:** family from name *and* `0x1002`; device-id allowlist (920 `0x73A0`,
  940 `0x02600200`, 950 `0x03600200`); Android 14+; require the package's declared ids to
  match; record `sgpu` presence from the kernel only as information; after load, verify the
  enumerated device is AMD/Xclipse before the first frame.
* **Safety:** a confirmation dialog before activation; "Reset to system driver" always
  reachable; the preference is written before the load, so a reboot cannot lose it.
* **Acceptance:** on an unequipped phone the package is refused or listed as unsupported;
  a forced failure still starts the game on the system driver; the record says `fallback`.
* **Device:** 920, 940 and 950; **Pending user testing**.

### T-DRV3 — Safety rails for every backend

* **Objective:** no incompatible driver is loaded because it was selected, and no failed
  attempt leaves a broken app.
* **Requirements:** one preflight order (family → id → Vulkan level → deps → alignment →
  name), one post-load check (enumerated vendor/device against the expectation, then
  `vkCreateInstance`), automatic fallback on either failure, and a reset that clears the
  selection even after a crash loop (attempt counter, reset after N failed starts).
* **Acceptance:** a deliberately wrong-vendor package, a truncated `.so`, a glibc build and
  a 4 KB-aligned build are each refused at the earliest possible step, with a reason; each
  refusal leaves the game startable on the system driver.

### T-DRV4 — Packaging and release

* **Objective:** ship only what is verified. `assets/drivers/{mali,xclipse}` stays empty
  unless the owner approves a specific package and its licence.
* **Acceptance:** `verify_apk.sh` lists every packaged library with ABI, ELF machine,
  `DT_NEEDED`, 16 KB alignment and SHA-256; the four hook libraries are present; no
  package is added without a recorded source, version and licence; the APK still loads on
  an Adreno phone with no driver selected.

### T-DRV5 — Device matrix (owner)

* **Objective:** the only evidence that decides "supported".
* **Matrix:** Adreno (Turnip), Mali-G52 (v7), Mali-G78 (v9), Mali-G710 (v10),
  Xclipse 920/940/950, PowerVR (expect refusal).
* **Acceptance per row:** the Drivers page names the family and the package; a match starts
  and renders one match; a mismatch is refused; reset returns to the system driver; the
  status record and `game.log` match what happened.

### Still open — owner input needed

1. **Xclipse risk:** is a documented reboot risk acceptable behind a warning, or should
   Xclipse stay recognition-only like PowerVR?
2. **Bundling:** should any driver package ship inside the APK (licence, size, staleness),
   or stay import-only?
3. **Mali target:** which phone is the first Mali test target — G52, G78 or G710? The
   allowlist is written from that answer.
4. **PowerVR:** accept "no support" as final, or fund a vendor-HAL bridge later?

---

## 10. Competitor driver review — PES 2018 port 1.0-06.12.1803 (2026-12-11)

Read-only. The APK was downloaded from the link the owner supplied, inspected, and
deleted nothing. No code from it is used. This section corrects §8.3 and revises the
recommendations in §9; the earlier text stays, with pointers.

### 10.1 The file

| Field | Value |
|---|---|
| Link | the owner's Dropbox link (`…/PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`) |
| Name | `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` |
| Bytes | 134,399,798 |
| SHA-256 | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` |
| Package | `com.pes2018.port`, versionCode 489243, versionName `1.0-06.12.1803` |
| SDK | minSdk 28, targetSdk 35, compileSdk 37 |
| ABI | `arm64-v8a` only; seven native libraries |
| Vulkan feature | `android.hardware.vulkan.version` 1.1.128 |
| Same file as before? | Yes: identical SHA-256 to `downloads/competitor.apk` from the earlier texture study. Nothing new was downloaded into the repo. |

The package contains **no driver package and no driver asset**: `assets/` holds only
`spirv/nr_pipeline_recipes.bin`, `…_sem_bindless.bin` and `nr_spirv_seed.bin`. Drivers
come from download or import at run time.

### 10.2 Native libraries

| Library | Bytes | SHA-256 | `DT_NEEDED` |
|---|---|---|---|
| `libmain100.so` | 118,544,552 | `d08562eb…a4e502` | libandroid, liblog, libm, libOpenSLES, libdl, libGLESv1_CM, libGLESv2, libc |
| `libmain105.so` | 120,577,816 | `cc2f6c51…b33c2ec` | same as above |
| `libhook_impl.so` | 277,648 | `2a3d841a…ad79f426` | liblog, libandroid, libdl, libm, libc |
| `libmain_hook.so` | 3,936 | `be3c452d…4fee082a8` | libhook_impl + the same platform set |
| `libfile_redirect_hook.so` | 3,720 | `10b23f4b…f328e10` | libhook_impl + platform set |
| `libgsl_alloc_hook.so` | 4,032 | `0ebf8fcf…8856b044` | libhook_impl + platform set |
| `libarchive-jni.so` | 2,406,200 | `435a83d2…8931985` | liblog, libm, libdl, libc |

Two engine builds ship (`libmain100` = 1.00, `libmain105` = 1.05). **There is no
`libadrenotools.so`**: the loader is compiled into the engine, and `libhook_impl.so`
carries the hook code. Its strings are the upstream adrenotools ones
(`hook_android_dlopen_ext: loading custom driver: %s%s`, `… namespace not supplied!`,
`… applied libfile_redirect_hook`, `… applied libgsl_alloc_hook`, `vulkan.`), plus
`linkernsbypass_*` and `android_create_namespace*`. That is a statically linked
libadrenotools, not a new loader.

### 10.3 The actual driver sequence (Java and native)

| Step | Where | What happens |
|---|---|---|
| 1. GPU identity | Java, `b3.q()` | `EGL14` queries `GL_RENDERER`, lower-cased, cached in prefs `gpu_renderer`. Family = first match of `adreno`, `mali`/`immortalis`, `xclipse`, `powervr`, else `outra`. **No Vulkan vendor or device id is used anywhere.** |
| 2. Import | Java, `b3.v()` | A zip (or a bare `.so`) is unpacked into `filesDir/gpu_drivers/<name>/`; `meta.json` gives `libraryName`; the `.so` is checked by `b3.d()`. |
| 3. Validation | Java, `b3.d()` | Size 64 B – 512 MB; ELF64, `EM_AARCH64`, `ET_DYN`; rejects `libc.so.6` (glibc) and requires `libc.so`; requires `vk_icdGetInstanceProcAddr`, `vkGetInstanceProcAddr` or `HMI`. **No `DT_NEEDED` check, no 16 KB `p_align`, no `minApi`, no GPU-id or family check against the phone, and `meta.json` is read for `libraryName`/`name`/`driverVersion`/`description` only.** |
| 4. Selection | Java | Prefs `gpu_driver` = the folder name. `Q()` re-reads `meta.json` and returns null if the folder or library is gone. |
| 5. Activation | Java → native | `config.txt` in the app's external files gets `PES_GPU_DRIVER=<absolute path to folder>/<libraryName>`. The engine reads `config.txt` at start. |
| 6. Load | native, `libmain100` | Calls `adrenotools_open_libvulkan` with the app native library dir as hooks and the driver folder + name; opens `/system/lib64/libvulkan.so`; logs `Vulkan: driver customizado {} (hooks em {})`. Falls back to `libvulkan.so`/`libvulkan.so.1` ("Vulkan generico") when no driver is chosen. |
| 7. Instance | native | `vkCreateInstance` through the loaded entry point. |
| 8. Device | native | Enumerates; if the instance or the GPU fails: `Driver customizado falhou ao criar a instancia/GPU; usando o driver do sistema`, then retries the system loader in the same process. |
| 9. Fallback and recovery | native + Java | Native writes `gpu_driver_failed`. Java writes `gpu_driver_testing` before launch, deletes both on the next start, and shows a dialog: "The game closed with the driver … Go back to the system driver?" with **Voltar para o sistema / Manter**. |

So the split is: **Android** = identity, import, shallow validation, persistence, curated
download list, prompts. **Native** = loader, instance, device check, fallback, crash
markers. The loading mechanism is the same for every family: there is **no Mali,
PowerVR or Xclipse code path** in the loader.

### 10.4 Per family

| Family | What the APK actually does | Evidence class |
|---|---|---|
| **Adreno** | Default download source `K11MCH1/AdrenoToolsDrivers`; import accepts any `.zip`/`.so`; same adrenotools path. This is the path the port is built around and the only one its own text assumes. | Verified in code. |
| **Mali** | Family is detected by `GL_RENDERER`; default sources `faux123/panvk-faux123-driver-rg556` (Retroid Pocket 4 Pro, Mali-G52 MC2) and `JimVulkan/mali-panvk`; releases filtered to `.zip`, excluding `glibc`, `armv7`, `armeabi`. Loaded by the same adrenotools call. **No GPU-id check, no Vulkan-level check, no gralloc/`libui` check, no Midgard refusal.** | Verified in code (repo strings + switch); loading not verified on hardware. |
| **PowerVR** | Family is detected, the drivers page is active (only `outra` is refused), and the default source is `JimVulkan/img-pvr`. That project's v1.0.0 (27 Oct 2026) ships `meta.json` + `libvulkan_powervr.so` for arm64 and armv7, targets DDK 1.11 via `/dev/dri/renderD128`, needs no root, and is **tested only on a GE8320 (Redmi 9C, Helio G35)**, with Vulkan 1.3, gralloc presentation, no geometry or tessellation, slow, not conformance-tested. | Package verified from its release page; the competitor's *loading* of it is not established: no device evidence, no special env (`PVR_I_WANT_A_BROKEN_VULKAN_DRIVER`) is set. |
| **Xclipse** | Family detected by the name; default source `JimVulkan/radv-xclipse`; same adrenotools call. No device-id allowlist, no `sgpu` check, no reboot warning. Samsung's own HAL stays the fallback. | Repo verified in code; RADV package verified from its release notes; loading on Xclipse not established. |

No device-test evidence exists anywhere in the APK. The licence text ("open drivers for
Mali, Xclipse and PowerVR") is a credit line, not a compatibility claim.

### 10.5 Against our v70

| Item | Competitor | v70 | Reading |
|---|---|---|---|
| Loader | static libadrenotools inside the engine + four hook libs | `libadrenotools` fetched and linked + four hook libs | Same mechanism; ours is a separate library, theirs is folded in. |
| Hook names | identical strings and `vulkan.` filter | identical | Confirms the approach; nothing to copy. |
| Entry points | ICD / `vkGetInstanceProcAddr` / `HMI` (same three) | same three | Ours also negotiates the ICD interface version. |
| GPU identity | `GL_RENDERER` string, cached | Vulkan `vendorID`/`deviceID` + name (`gpu_probe.cpp`) | **Ours is stronger**; theirs cannot see Vulkan ids at all. |
| Import validation | ELF64/ARM64/DYN, libc not glibc, one entry point, size bound | same plus `DT_NEEDED` allowlist, 16 KB `p_align`, `minApi`, declared GPU ids/families, required Vulkan level and extensions | **Ours is stronger.** |
| Family gate | only `outra` is refused; every other family gets the same generic loader | Adreno and Mali sections; PowerVR/Xclipse not offered a package | Theirs is wider and less safe. |
| Curated sources | four default GitHub repos by family, plus a free-text repo | Turnip feeds only | **Worth adopting as metadata, not as auto-install.** |
| Persistence | prefs folder name; re-reads `meta.json` each start | `DriverStore` directory + meta; selection in prefs | Equivalent. |
| Activation | `config.txt` env line before process start | `Select()` before `vkCreateInstance` in the same process | Ours is simpler. |
| Verification after load | instance + GPU, then in-process fallback | `VerifyCustomDriver` (expected vendor/device) + presenter fallback | Equivalent; ours checks expected ids. |
| Crash recovery | `gpu_driver_testing`/`gpu_driver_failed` files + dialog offering revert | status record + automatic fallback, but **no dialog after a crash** | **Their technique is worth adopting.** |
| Packaging | engine + hooks + archive JNI, no driver | engine + hooks + archive JNI + C++ runtime, no driver | Equivalent. |

### 10.6 Revised recommendations for §9

1. **Adreno — keep.** No change. The competitor confirms the design.
2. **Mali — import-only, G52 first.** Keep T-M1/T-M2, but the curated list is now
   evidenced: `faux123/panvk-faux123-driver-rg556` (G52 MC2) and `JimVulkan/mali-panvk`.
   Ship no binary. Add the competitor's lesson in reverse: their loader accepts any
   family's zip with no GPU check, which is exactly the failure we must not copy.
3. **PowerVR — recognition-only until a device test passes.** Replace "no package exists"
   with "one package exists (`img-pvr`), verified on GE8320 only, DDK 1.11 only, slow,
   no geometry shaders". Do not build a loader yet; do not ship the zip. Owner decision
   becomes: is a GE8320-class target in scope at all?
4. **Xclipse — recognition-only.** Keep it. The competitor offers RADV with no id check
   and no reboot warning; that is not convincing evidence of a *safe* mechanism. Revisit
   only with a volunteer device and a recovery plan.
5. **Adopt two techniques:** the post-crash revert prompt (T-DRV6), and a curated,
   displayed source list per family (T-DRV7). Both are app-side and do not load anything.
6. **Do not adopt:** family detection by `GL_RENDERER` alone (keep Vulkan ids), loading a
   package for a family with no device check, or a downloader that installs straight into
   the active slot.

### T-DRV6 — Post-crash revert prompt

* **Objective:** after a custom driver crashes or fails before the first frame, the next
  start says so and offers "Back to system driver" as the default action.
* **Approach:** a marker file written before launch and cleared after a good frame, like
  the competitor's `gpu_driver_testing`/`gpu_driver_failed`, plus the existing status
  record. UI-only; no loader change.
* **Acceptance:** a forced failure shows the dialog once; "Back to system" clears the
  selection; "Keep" leaves it; the marker never survives a good run; the game always
  starts.

### T-DRV7 — Curated source list, displayed not installed

* **Objective:** show, per family, where a matching driver can be obtained, with the
  upstream project, version, tested GPUs and the words "not tested on this phone".
* **Constraint:** no automatic install, no bundled zip, no GitHub download in this round.
* **Acceptance:** Adreno, Mali and (greyed) PowerVR/Xclipse rows show the source and its
  verified limits; nothing is downloaded without a tap; the strings name the projects.

### Still open after this review

* Which PowerVR phone, if any, is a target? Without one, the img-pvr package cannot be
  validated for this game.
* Does `img-pvr` need `PVR_I_WANT_A_BROKEN_VULKAN_DRIVER=1` on a GE8320? The competitor
  never sets it; the release says the tested GPU renders. Not established.
* Does the competitor actually render on any Mali or Xclipse phone? No evidence exists in
  the APK, and no device test was reported to us.
