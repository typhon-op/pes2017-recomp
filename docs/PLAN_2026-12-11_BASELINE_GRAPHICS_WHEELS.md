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
---

## 11. Field report on v71 (2026-12-11, investigation only)

**State: investigation and planning. No source file, build input, APK or
document other than this one was changed. Nothing below is implemented.**

This section answers the owner's report on the tested `v71` build: nine UI,
touch, graphics and gameplay defects plus one high-priority crash on an
Adreno 830 phone at Kick Off. Everything here is a static finding from the
repository, the shipped APK, the recovered checkpoint and the log excerpt the
owner supplied. No device was available in this session.

### 11.1 The artefacts, hashed

| Artefact | Size (B) | SHA-256 | Note |
|---|---|---|---|
| GoFile `OwmO2NAj` → `pes17-tfix22-v71-driver-management.apk` | 59,144,171 | `9d0be6c4fce3901720f6b10b95c6025b248bff551dd4efc76b0c93ee9ab58700` | md5 `4cab6c2002feea501895e91b4cae8e4c` |
| GoFile `AxbfZsaT` → same filename | 59,144,171 | `9d0be6c4…9ab58700` | byte-identical |
| Filebin `pes17v71.zip` | 59,144,171 | `9d0be6c4…9ab58700` | despite the name, the payload is the APK itself, not a zip of several files |
| GoFile `raPmmbBe` → `pes2017-recomp-v71-build-checkpoint.tar.gz` | 1,111,490,560 | `fa7fecbc396f1daa651bd9f68d92898023786d9b883a4ea3c0f5c8a8579aba78` | **truncated**, see 11.4 |
| Dropbox `default.xex` | 32,493,568 | `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` | matches `BuildConfig.PES_XEX_SHA256` |

Conclusion: **one** v71 application exists, and all three links serve the same
bytes. `pes17v71.zip` is not a second artefact.

The APK: package `com.pes2017.recomp`, versionCode **71**, versionName
`V0.3.0-drivers`, minSdk 26, targetSdk 35, `arm64-v8a` only, 482 entries,
`extractNativeLibs=true`, `isGame=true`. Natives: `libpes17.so`
(139,601,520 B, SHA-256 `df1797e2d8c179ff9d34cf5de1aa642db23b3daf71e6321b256dd3f41bbc4c03`),
`libc++_shared.so`, `libarchive-jni.so`, `libadrenotools` helpers
(`libmain_hook.so`, `libhook_impl.so`, `libgsl_alloc_hook.so`,
`libfile_redirect_hook.so`).

### 11.2 The engine inside v71

`libpes17.so` is the recompiled guest plus the runtime. Its `.dynsym` carries
725,872 functions/objects. Compared with the v70 engine
(139,601,248 B, `dc9411b6…ceccec1`), **only the driver module differs**:

| Symbol | v70 | v71 |
|---|---|---|
| `android::driver::ConfirmGoodFrame()` | absent | 140 B, new |
| `android::driver::Open(std::string&)` | 5,916 B | 5,264 B |
| `android::driver::status::ReasonOf(char const*)` | 280 B | 308 B |
| `std::string::operator=` thunk | absent | 0 B |

No renderer, presenter, d3d, pipeline or framebuffer function changed size.
The whole-file byte diff is large only because every relative branch moved
after the relink.

The v71 engine **does** contain the current BC policy (`PES17_ADRENO_BC`,
`vulkan: Adreno BC sampling on, as the reference does…`), `PES17_TEMP_LIMIT`
and `PES17_FRAMEGEN`. So it is a build of a tree close to the present one, and
it is **not** the engine in the v68 checkpoint (see 11.4).

### 11.3 The repository, as found

- Remote `origin` = `https://github.com/typhon-op/pes2017-recomp.git`.
- Checked-out branch: `freebuff/8f15a7b62119ddcf67c87eaf`. **There is no local
  branch named `tfix22`**, and no remote-tracking copy of it in this clone. The
  content is tfix22's: HEAD is
  `61467f3e8b183d2ce5a7e776075a5acd3958419a` ("Implement universal GPU driver
  management milestone"), a descendant of `78dd925`, the tfix22 commit that
  `CHECKPOINT-RESUME.md` names.
- Tracked working tree: clean (no modified or deleted tracked file). Untracked:
  the previous session's comparison scratch (`x70/`, `x71/`, `dex70/`,
  `dex71/`, `s*.txt`, `*.py`, `.ck`) and this session's `invest/` (downloads,
  recovered engine, scripts). Nothing was reset, stashed or discarded.
- `PROJECT_HANDOFF.md` (3,843 lines), `docs/IMPLEMENTATION_PROGRESS.md` (1,898),
  `CHECKPOINT-RESUME.md` (237) and this plan were read and agree with the code
  on every point checked below.

### 11.4 The checkpoint that was supplied

`pes2017-recomp-v71-build-checkpoint.tar.gz` is a gzip of a `downloads/` tree.
`gzip -t` fails: **unexpected end of file**, and the server's own
`Content-Length` is 1,111,490,560, so the upload itself is cut. Streaming it
recovers 626 entries (the v71 and v69 APKs, the PES 2018 competitor APK, an
unzipped v68 APK under `apk/`, and the real checkpoint
`downloads/pes17-tfix22-checkpoint-2026-12-11-vc68.tar.zst`, itself cut at
684,301,312 B and failing `zstd -t` with "premature end").

The nested vc68 archive still streams 13,695 entries before the cut, including
its tail: `engine/libpes17.so` (139,541,264 B), `engine/libpes17-unstripped.so`,
`engine/libppc_recomp.a`, `build-android/` (1,712 objects, `.ninja_log`,
`.ninja_deps`, `build.ninja`, unstripped `libpes17.so`) and `build-tests/`.

Recovered and verified: `engine/libpes17.so`, SHA-256
`b9b8c1c0ce2a0c5aa4442d963d57dd4949b794e815b31d0b1c7b5f007c7bb018` —
**byte-identical to the engine in the v68 APK** (`apk/AndroidManifest.xml`
says versionCode 68). It is **not** v71's engine (`df1797e2…`).

So: the checkpoint proves a **complete** native build (compiled guest, linked
`libppc_recomp.a`, stripped engine, test binaries) of **versionCode 68**. It
cannot reproduce v71's engine as it stands, because the source that produced
v71's driver module is not in it. `CHECKPOINT-RESUME.md` names a second copy of
the same checkpoint (910,975,399 B, SHA-256 `6a4a3d12…7c9`, storage.to
`lOqczFxS6`, GoFile `i6lX1EG3`) that is **not** truncated; that copy is the one
to re-download.

### 11.5 Findings, issue by issue

#### 11.5.1 Portrait main menu (U1)

`AndroidManifest.xml` declares `MainActivity` with
`android:screenOrientation="sensorLandscape"`; the v71 APK confirms it
(`screenOrientation="6"`). `GameActivity` is `sensorLandscape` too, which is
correct for a match. A complete portrait layout exists and is packaged
(`res/layout-port/activity_main.xml`, same view ids, entries on top, details
below), but it can never be inflated because the activity cannot be portrait.
`MainActivity` sets no orientation at runtime.

**Cause (verified): the manifest lock, nothing else.** The portrait layout
already exists and shares the ids `MainActivity` binds.

#### 11.5.2 HUD, IMAGE, CONTROLS rows (U2)

`layout/activity_main.xml` (and its `layout-port` twin) contains rows
`image_settings`, `gpu_settings`, `controls_hub`, `hud_settings`, wired in
`MainActivity.onCreate` to `ImageSettingsActivity`, `GpuSettingsActivity`,
`ControlsHubActivity`, `HudSettingsActivity`. Those four pages stay reachable
from `SettingsActivity`/`ControlsHubActivity`/pause menu, so removing the rows
removes duplicates, not features. `MainMenuReachabilityTest` asserts every row
in both layouts is wired, so it must be updated with the removal.

#### 11.5.3 Graphics Drivers button row (U3)

`res/layout/activity_driver.xml` already puts Download and Import on one
horizontal row (two `layout_weight=1`, 44 dp buttons, 8 dp gap) and Catalogue
on its own row 6 dp below. The visual mismatch is the **background**: Download
uses `bg_crystal_download` (filled blue gradient, lit rim), Import and
Catalogue use `bg_crystal_import` (dark translucent chip with an outline).
The v71 APK packages eight drawable references in this layout, matching the
source. **Smallest fix: give Import (and Catalogue) the Download drawable**,
or add one shared `bg_crystal_primary` used by all three; no layout surgery.

#### 11.5.4 GPU/DRIVER row and automatic profiles (U4)

- The main menu row `gpu_settings` opens `GpuSettingsActivity`: profile picker
  (`assets/gpu_profiles.json`), per-field overrides, reset. The separate
  `driver` row opens `DriverActivity` (the Graphics Drivers page). Removing
  `gpu_settings` therefore removes the profile UI and leaves driver management
  intact.
- Automatic application happens twice, without a profile picker:
  `GameActivity.applyOptions()` calls `gpuProfile()` (match on the cached probe
  identity) → `GpuRouter.resolve(profile, stored, overrides, economy)`, and
  `MainActivity.showActiveRun()`/`activeProfile()` does the same for the panel.
  `GpuRouter.log()` writes `gpu: profile=…` to `game.log`.
- `DeviceProfile.ensurePreset()` also writes a one-time preset from the GPU/CPU/
  RAM tier at launcher start; `DeviceProfile.ensureAniso()` writes one value.
  This is a second automatic override, GPU-tier driven.
- Digital logic worth keeping: `GpuProbe`/`GpuInfo` (diagnostics),
  `DriverVendor`, `DriverActivation`, `DriverStore`, `DriverCatalogue`,
  `DriverApplier`, `MaliCompat`, the native `PES17_ADRENO_BC`/`PES17_MALI_COMPAT`
  branches and the engine's own fallbacks.

**Planned split:** remove the automatic *settings* layer (profile match,
overrides, tier preset writes), keep the *identification and capability* layer
(probe, vendor, driver policy, native compat branches, and the `gpu:` line as a
diagnostics record with `profile=none`).

#### 11.5.5 Sprint glow (T1)

Already implemented and wired: `SprintGlow.OPTIONS` holds ten ARGB colours
(blue default, then cyan, green, lime, amber, orange, red, pink, violet,
white); `Prefs.sprintGlow` stores one word and normalises an unknown word to
blue; `TouchOverlayView` passes `SprintGlow.color(prefs.sprintGlow)` to
`StickArt` with `sprintHalo = isMatchStick && sprintRunning()`; the preview page
and `QuickGraphics` read the same value.

The defect is **placement**: the only editors are the ten-swatch row in
`SettingsActivity` (Controls) and the pause-menu cycle. `LeftStickActivity` and
`activity_left_stick.xml` end at the Sprint Ring (`left_stick_sprint`) and offer
no colour control.

**Fix: add one row directly under the Sprint Ring** (label + `Spinner` of the
ten colours, writing `prefs.sprintGlow`), with no change to `StickArt`, the
latch, RB, or the drawing of the normal stick.

#### 11.5.6 Crowd and Temperature controls (T2)

`activity_settings.xml` draws both as `Button`s in a horizontal `LinearLayout`
(`crowd_full`/`crowd_half`/`crowd_none`, `temp_off`/`temp_42`/`temp_40`/`temp_38`,
style `TabEntry`); `SettingsActivity` sets `isSelected` and writes
`Prefs.crowdLevel` / `Prefs.temperatureLimit` on click. The "Performance HUD"
section on the same page is a `RadioGroup` (`hud_level`), which is the style the
owner wants. The IMAGE page has its own button rows for the same keys.

Values, keys and migration are already sound: `crowdLevel` 0/1/2 with the
legacy `crowd` boolean mirrored, `temperatureLimit` 0/42/40/38. Native side:
`PES17_CROWD_LEVEL` is read once by the renderer;
`PES17_TEMP_LIMIT` feeds `dynamic_scale`'s ceiling and needs the Android
temperature sampler (`TempSampler`).

**Underlying behaviour is not yet proven.** No device log in this session shows
`PES17_CROWD_LEVEL` or `PES17_TEMP_LIMIT` taking effect, and the engine work on
the same area (T-G1, T-F1) is not all in the shipped `.so`. The plan treats this
task as a UI correction plus a separate verification item.

#### 11.5.7 JCK (T3)

`jockey` is a `TRIGGER` control with `toggle = true`, `role = JOCKEY`, label
`JCK`, shipped `visible: false`: declared in `ControlLayout`'s default pad
(`place("jockey", …)`), in `BuiltinLayout`'s JSON, labelled in two `when`
branches, and available from the editor palette. It has no other dependency.
Saved pads are read by `ControlLayout`'s reader, which already drops a removed
control (`rs_dpad` is the precedent) and ignores an id the default pad no longer
declares — so removing it cannot corrupt a saved layout.

#### 11.5.8 Skill Wheel on CORNER / FREE KICK (T4)

In `ControlEditPanel.show()`:
`wheel.visibility = if (element.kind == TRICK || element.kind == SET_PIECE) VISIBLE else GONE`.
A CORNER or FREE KICK element therefore shows a row labelled **Skill Wheel**,
which opens `showSetPieceWheel()` — a read-only list of that wheel's five
directions. The label is wrong for those two controls and the row duplicates
information that belongs with the control. Corner and free-kick input,
`SetPieceWheel.actionAt`, the arm window and the real skill wheel are separate
code and are not affected by hiding that row.

#### 11.5.9 SET PIECE size and place (T5)

`ControlLayout`'s default pad: SELECT (`back`) at `centre-40, 37`, 54 dp; START
(`start`) at `centre+60, 37`, 54 dp; SET PIECE toggle at `-352, -268`, 64 dp,
`visible=false`. So it is the wrong size (64 vs 54), in the wrong place (the
upper-left band, not beside START), and nothing about SELECT/START placement
accounts for it. Positions are stored as fractions of the window, so a change to
the default pad affects **new and reset layouts only**; an existing saved layout
keeps its own coordinates unless a migration rewrites them.
### 11.6 The Adreno 830 Kick Off crash — analysis

What the supplied text establishes (and nothing more):

- `[i] pacing: 0 swaps in the last 600 blanks` repeats: the guest's own vblank
  keeps running (60 Hz) while **no frame is swapped for at least 30 s**.
- Both named guest threads sleep 15-18 ms per iteration, from the same routine
  (`832D227C`): the guest is waiting, not spinning.
- One `d3d: waiting for fence 00000005; retired 00000001 …, issued 00000007` at
  the start.
- `perf: no graphics pipeline session (error 16)`, the missing
  `VK_KHR_present_wait`, `gpu: no graphics interrupt callback to call yet
  (00000000)` and `unimplemented: NetDll_XHttpStartup` are warnings from
  start-up paths.
- The text ends at `[i] android: paused`.
- The HUD line names the run: `none · Dynamic Rendering (VK 1.3) · CPU
  Decompress (Mali Fallback)` — profile `none`, dynamic rendering, and
  **software BC decode**.

What the code adds:

- `vk::Presenter` does **not** deadlock silently: after 250 ms without the
  window taking a frame it logs `vulkan: the window took no frame in 250 ms`
  (up to four times). No such line is in the excerpt, so the presenter thread
  was not the one stuck waiting for the renderer, and the renderer was not
  blocked in `WaitUntilTaken`.
- `vkAcquireNextImageKHR(..., UINT64_MAX, ...)` and the presenter's own fence
  waits are unbounded; if acquire returned nothing, that same warning would not
  appear — so a presenter-side stall cannot be excluded by that argument alone,
  but it is the renderer that does not swap.
- `vk::pipeline::TextureCompressionBC()` is false on this run. With the T-G1
  policy in this tree that means either the driver does not report BC sampling,
  or `PES17_ADRENO_BC=all` is set. Every BC texture then decodes on the CPU,
  which is exactly the load that begins at Kick Off (crowd, stadium, kits).
- The v71 engine differs from v70's **only** in the driver module (11.2), so no
  rendering change in v71 introduced this. The crash therefore belongs to the
  engine both builds share, the Android settings, or the device driver.

Ranked hypotheses, with the evidence for and against:

| # | Hypothesis | For | Against |
|---|---|---|---|
| H1 | Guest render thread blocked on a GPU fence that never retires (fence 5), so no present is queued | the fence line shows `issued 7 > retired 1`; 0 swaps; no Vulkan error logged | one line only; a permanent block usually repeats its own sleep lines |
| H2 | Long stall in the BC software decode / texture upload at Kick Off, on the render thread | HUD says software BC decode; that workload starts at Kick Off; 0 swaps for 30 s fits | should recover; owner reports an exit, not a slow load; needs the full log to see the decode path |
| H3 | Native crash (SIGSEGV/SIGABRT) inside Kick Off, after the last line | owner calls it a crash; the log excerpt may end before the fatal line | `android: paused` is a lifecycle callback, not something a dying process usually logs; zero `[e]` lines |
| H4 | Android lifecycle: the activity paused (Home, dialog, ANR sheet) and the runtime stopped presenting by design | last line is `android: paused`; `WaitUntilTaken` skips when not resumed | 0 swaps began well before the pause |
| H5 | ANR / system kill while the render thread was stalled | a 30 s stall with no swap is a classic ANR shape | no `ANR in …` and no `Force finishing` line in the excerpt |
| H6 | Deadlock on the guest call turn or a never-registered graphics interrupt | `gpu: no graphics interrupt callback to call yet (00000000)` at start | one warning only; the callback is normally registered during start-up |

None of these is confirmed. H1, H2 and H3 are the ones the next evidence can
separate.

**Evidence required (owner's phone, no fixes first):**

1. Full `game.log` (the whole file, not the summary screen): it holds the
   `vulkan: Adreno BC …` line, the driver line, the `gpu:` profile line, and
   every `[e]`/fatal line before the pause.
2. `adb logcat -b all -v threadtime -d > logcat.txt` taken right after the
   freeze, plus `adb shell dumpsys activity processes | grep -i pes2017`.
3. While it is frozen: `adb shell debuggerd -b <pid>` (a thread backtrace), and
   afterwards `/data/tombstones/*`, `adb bugreport`, `/data/anr/*`.
4. Kernel GPU faults: `adb shell dumpsys SurfaceFlinger`, and, if rooted,
   `adb shell dmesg | grep -iE "kgsl|gpu|fault|hang|iommu"`.
5. Device facts: exact model, Android version, driver version/`driverVersion`
   from the Vulkan probe, refresh rate selected, graphics settings (FPS limit,
   frame generation, BC mode), system driver or a custom package.
6. **The same Kick Off on v70** (`apks/v70.apk`, same settings, same driver).
   If v70 also stops, v71 is not the cause.

### 11.7 Tasks

Every task lists: objective, files, current behaviour and evidence, cause,
proposed fix, dependencies, tests, device tests, acceptance, risks/rollback,
commit milestone.

#### V71-C1 — Capture the crash evidence (highest priority)

1. **Objective:** replace the six hypotheses with one answered question: crash,
   stall, or lifecycle.
2. **Files:** none changed. `LogUi.kt`, `LogSummary.kt`, `MainActivity.showLog()`
   for how a full log is exported.
3. **Current behaviour:** the owner supplied the in-app summary (51 warnings,
   0 errors, last lines only). It cannot show the BC path, the driver line or a
   fatal signal.
4. **Cause:** unknown; evidence missing.
5. **Proposed action:** the owner exports the whole log ("View log → Whole log →
   Share"), takes the logcat/tombstone/bugreport of 11.6, and records the v70
   result.
6. **Dependencies:** none. Blocks C4.
7. **Host tests:** none.
8. **Device tests:** the six items in 11.6.
9. **Acceptance:** one of H1–H6 is either excluded or supported by at least two
   independent sources (log + backtrace/tombstone, or log + v70 comparison).
10. **Risks / rollback:** none; read-only.
11. **Milestone:** no commit; the evidence goes into the next planning round.

#### V71-C2 — Diagnostic instrumentation for a stalled renderer

1. **Objective:** make a stall self-describing, so the next report needs no
   guesswork.
2. **Files:** `runtime/gpu/d3d_hooks.cpp` (fence wait), `runtime/gpu/gpu.cpp`
   (`pacing:` line), `runtime/gpu/vulkan/presenter.cpp` (`PresentedFrames`,
   `PresenterReport`), `runtime/android/jni.cpp` (`nativeEngineReport`),
   `android/.../GameActivity.kt` (report trigger).
3. **Current behaviour:** a fence wait is logged only in the first eight
   occurrences and only when it looks late; the `pacing:` line counts swaps but
   does not say which guest thread queued the last one, nor whether a fence wait
   is outstanding.
4. **Cause:** instrumentation gap, not a defect.
5. **Proposed fix:** behind an off-by-default flag (`PES17_HANG_TRACE=1`), a 5 s
   watchdog on the render path that logs: the serial of the last queued and last
   presented frame, the outstanding d3d fence (issued/retired), the count of
   textures decoded on the CPU in the last second, the pipeline builds in
   flight, and the guest routine of each stalled thread. Also log every fence
   wait over 500 ms, once per second (rate-limited).
6. **Dependencies:** C1 (to know which signals matter).
7. **Host tests:** a `tests/hang_trace_test.cpp` over the pure rate-limit and
   "is this a stall" arithmetic; no Vulkan.
8. **Device tests:** one match on the Adreno 830 with the flag on; the watchdog
   line appears only when frames stop.
9. **Acceptance:** after a forced stall, exactly one watchdog block per 5 s with
   non-zero fence/wait data; a normal match emits none.
10. **Risks / rollback:** log volume; the flag defaults off and the code path is
    one branch.
11. **Milestone:** `diag: describe a stalled renderer instead of guessing`
    (native, after the engine rebuild in R1).

#### V71-C3 — v70 / v71 A/B on the same device

1. **Objective:** decide whether v71 introduced anything at all.
2. **Files:** none. `apks/v70.apk` and `apks/v71.apk` are the inputs.
3. **Current behaviour:** static evidence (11.2) says the engines differ only in
   the driver module, so the A/B should agree.
4. **Cause:** unknown.
5. **Proposed action:** install v70, run Kick Off with the same settings and
   driver, record the result; then v71 again.
6. **Dependencies:** C1.
7. **Host tests:** none.
8. **Device tests:** two runs, same match, same settings.
9. **Acceptance:** a written result — "v70 stalls / does not stall" — with the
   same evidence set as C1.
10. **Risks:** downgrading needs an uninstall (versionCode 70 < 71); the app's
    own `SaveBackup` holds the saves. Rollback: reinstall v71.
11. **Milestone:** none.

#### V71-C4 — Fix the cause the evidence names

1. **Objective:** one targeted fix, chosen by C1/C2, not before.
2. **Candidates, ready when their hypothesis is confirmed:**
   - If **H2**: verify the BC route on this device (why
     `TextureCompressionBC()` is false on an Adreno 830) and give the CPU decode
     a budget plus a first-frame log line naming decoded texture bytes.
     Files: `runtime/gpu/vulkan/pipeline.cpp`, `runtime/gpu/vulkan/texture*.cpp`.
   - If **H1/H6**: give each unbounded GPU wait a bounded form with a logged
     timeout and a clean fallback frame, and register the interrupt callback
     before the first draw. Files: `runtime/gpu/d3d_hooks.cpp`,
     `runtime/gpu/gpu.cpp`, `runtime/gpu/vulkan/presenter.cpp`.
   - If **H5**: move the Kick Off texture work off the guest's present path.
   - If **H4**: no engine change; document the lifecycle and close C1.
3. **Dependencies:** C1, C2, C3.
4. **Host tests:** the existing `texture_*`, `dynamic_scale_test`,
   `bc_decoder_test` (needs Vulkan headers) plus one new test per change.
5. **Device tests:** the Adreno 830 run that failed, repeated three times.
6. **Acceptance:** Kick Off reaches a rendered frame three times in a row, with
   the C2 watchdog silent and no fence over 500 ms.
7. **Risks / rollback:** a BC policy change touches every texture path; keep it
   behind `PES17_ADRENO_BC` so `all` restores today's behaviour.
8. **Milestone:** one commit per confirmed cause.

#### V71-U1 — Portrait main menu

1. **Objective:** the launcher opens in portrait and rotates; a match stays
   landscape.
2. **Files:** `AndroidManifest.xml` (`MainActivity`),
   `layout-port/activity_main.xml`, `MainActivity.kt`,
   `tests/.../MainMenuReachabilityTest.kt`.
3. **Current behaviour / evidence:** `sensorLandscape` in the manifest and the
   APK; the portrait layout is packaged but unreachable.
4. **Cause:** manifest lock only.
5. **Fix:** set `MainActivity` to `fullUser` and keep `GameActivity` at
   `sensorLandscape`; check `layout-port` for the scroll and the footer strip;
   keep `configChanges`.
6. **Dependencies:** none. Parallel with U2–U4.
7. **Tests:** update `MainMenuReachabilityTest` (it asserts landscape today);
   add a check that only `GameActivity` is locked.
8. **Device:** open the launcher in portrait, rotate, open Settings, return,
   start a match, quit.
9. **Acceptance:** the launcher is usable in both orientations, no clipped row
   at 360×640 dp, the match still sensor-landscape.
10. **Risks:** a portrait list of 15 rows needs its scroll view; `MenuColumn`
    already scrolls. Rollback: one attribute.
11. **Milestone:** `menu: the launcher opens in portrait again`.

#### V71-U2 — Remove the HUD, IMAGE and CONTROLS rows

1. **Objective:** three fewer duplicate rows on the main menu.
2. **Files:** `layout/activity_main.xml`, `layout-port/activity_main.xml`,
   `MainActivity.kt`, `MainMenuReachabilityTest.kt`.
3. **Current behaviour:** rows `image_settings`, `controls_hub`,
   `hud_settings` open the same pages Settings already opens.
4. **Cause:** leftover from A3, when the shell's tabs became rows.
5. **Fix:** delete the three `Button`s and their wiring; keep the activities and
   their reachability from `SettingsActivity`.
6. **Dependencies:** none.
7. **Tests:** `MainMenuReachabilityTest` — no row, the page is still declared and
   still reachable from Settings.
8. **Device:** open Settings and confirm HUD/IMAGE/CONTROLS are there.
9. **Acceptance:** no row on either layout; the three pages still open.
10. **Risks:** one tap more for a player who used the row; rollback is the diff.
11. **Milestone:** `menu: one way into IMAGE, CONTROLS and HUD`.

#### V71-U3 — One visual style for the driver actions

1. **Objective:** Download, Import and Catalogue read as one family.
2. **Files:** `layout/activity_driver.xml`, `drawable/bg_crystal_*.xml`.
3. **Current behaviour:** Download is filled, Import/Catalogue are outlined; the
   row and the line break are already correct.
4. **Cause:** two drawables by design.
5. **Fix:** point Import and Catalogue at `bg_crystal_download`, or add one
   `bg_crystal_primary` with that gradient and use it three times; keep the
   disabled state the drawable already defines.
6. **Dependencies:** none.
7. **Tests:** XML parse plus a device screenshot (this is a visual task).
8. **Device:** the page at 360 dp and 411 dp wide, light and dark mode.
9. **Acceptance:** the three buttons share colour, corner radius and rim;
   Catalogue is on its own line, 6 dp lower.
10. **Risks:** two primaries compete for attention, which is what was asked for.
    Rollback: the attribute values.
11. **Milestone:** `driver: one button style for download, import and catalogue`.

#### V71-U4 — Remove the GPU row and the automatic profiles

1. **Objective:** the app never changes the player's graphics settings by
   itself; GPU identification and driver management stay.
2. **Files:** `MainActivity.kt` (`gpu_settings` row, `activeProfile()`,
   `showActiveRun()`), `GameActivity.kt` (`gpuProfile()`, `applyOptions()`),
   `GpuRouter.kt`, `GpuProfiles.kt`, `GpuSettingsActivity.kt`,
   `layout/activity_gpu_settings.xml`, `DeviceProfile.kt`
   (`ensurePreset`/`ensureAniso`), `ActiveSettings.kt`,
   `assets/gpu_profiles.json`, and the tests `GpuRouterTest`,
   `CapabilityDefaultsTest`, `GpuProfileMatchTest`, `GpuSettingsTest`,
   `MainMenuReachabilityTest`.
3. **Current behaviour:** a matched profile overrides stored values for the run;
   `DeviceProfile` writes a one-time preset; the GPU row exposes the picker and
   per-field overrides.
4. **Cause:** P3-T03/P4-T02, kept on purpose at the time.
5. **Fix, in three steps:** (a) remove the row and park `GpuSettingsActivity` as
   unreachable (the A14 precedent) instead of deleting it; (b) resolve with
   `profile = null` and no overrides in `applyOptions()`, so the stored values
   are what the engine gets, and keep `GpuRouter.log()` with `profile=none` as a
   diagnostics line; (c) stop `DeviceProfile` writing settings (keep `detect()`
   for the specs line and `MaliCompat`'s use), and leave `economy()` as a report
   only or remove it — owner decision. Keep `PES17_ADRENO_BC`,
   `PES17_MALI_COMPAT`, the vendor branches and `GpuProbe` untouched.
6. **Dependencies:** U2 (same layouts). Run before R1.
7. **Tests:** `GpuRouterTest` gains "no profile ⇒ stored values";
   `ActiveSettings` reports stored values; `MainMenuReachabilityTest` has no GPU
   row and no route to it.
8. **Device:** a match on a device that used to match a profile: the `gpu:` line
   says `profile=none`, values are the stored ones, driver page unchanged.
9. **Acceptance:** no setting changes unless the player changes it; the probe and
   driver pages still report the GPU and the driver.
10. **Risks:** a low-end phone loses its tier preset and may default too high —
    keep the first-run defaults in `Prefs` and say so. A15's panel moves with the
    router. Rollback: restore `applyOptions()`'s profile argument.
11. **Milestone:** `graphics: the player's settings are the settings`.

#### V71-T1 — Sprint glow colour under Sprint Ring

1. **Objective:** choose the sprint halo colour from the left-stick page.
2. **Files:** `layout/activity_left_stick.xml`, `LeftStickActivity.kt`,
   `SprintGlow.kt` (read-only), `Prefs.sprintGlow` (existing).
3. **Current behaviour:** the colour exists and is drawn
   (`TouchOverlayView` → `StickArt`), edited only on Settings › Controls and in
   the pause menu.
4. **Cause:** the control was put on the Settings page, not this one.
5. **Fix:** label + `Spinner` (or ten dots, matching Settings) directly under
   `left_stick_sprint`, writing `prefs.sprintGlow`; no change to the pad.
6. **Dependencies:** none.
7. **Tests:** `SprintGlowTest` already covers normalise/colour; add a check that
   every `OPTIONS` id round-trips through `Prefs`.
8. **Device:** pick red, start a match, hold RB and sprint, see red; the stick's
   normal look and input unchanged.
9. **Acceptance:** ten choices, the shipped blue first; the halo is the only
   difference.
10. **Risks:** a tenth colour must stay readable over grass (white and lime are
    the risky ones).
11. **Milestone:** `controls: the sprint colour is chosen where the sprint is`.

#### V71-T2 — Radio buttons for crowd and temperature

1. **Objective:** both choices look and behave like Performance HUD.
2. **Files:** `layout/activity_settings.xml` (the two rows near lines 700-790),
   `SettingsActivity.kt` (lines ~197-223), `activity_image_settings.xml`
   (decide whether to match).
3. **Current behaviour:** `Button`s with `isSelected`; HUD is a `RadioGroup`.
4. **Cause:** A4 reused the IMAGE page's button row.
5. **Fix:** replace each `LinearLayout`+`Button`s with `RadioGroup`+`RadioButton`
   (`crowd_full/half/none`, `temp_off/42/40/38`, same ids, `SettingSwitch`
   style), one `setOnCheckedChangeListener` per group; the keys and values do not
   change, so no migration.
6. **Dependencies:** none.
7. **Tests:** a JVM test that the id→value mapping is unchanged; XML parse.
8. **Device:** the page at a large font size; both pages agree.
9. **Acceptance:** one selection visible at a time, radio semantics for
   TalkBack, values unchanged in `Prefs`.
10. **Risks:** the `isSelected` styling disappears; do not reuse `TabEntry` on a
    `RadioButton`. Rollback: the old block.
11. **Milestone:** `settings: radio buttons for crowd and temperature`.

#### V71-T3 — Remove JCK

1. **Objective:** no JCK control anywhere.
2. **Files:** `ControlLayout.kt` (`place("jockey"…)` and the two label branches),
   `BuiltinLayout.kt` (its JSON row), `ControlEditPanel.kt` (palette entry, if
   listed), `docs/touch-controls.md`, tests that count controls.
3. **Current behaviour:** hidden by default but addable, label `JCK`.
4. **Cause:** a convenience toggle the owner no longer wants.
5. **Fix:** delete the three declarations and the doc row; the reader already
   drops an id the default pad no longer has (the `rs_dpad` precedent), so a
   saved layout containing `jockey` loads without it and without a reset. Normal
   LT works; the latch is reachable only by that id.
6. **Dependencies:** none.
7. **Tests:** a layout-load test with a saved `jockey` element: the pad loads,
   `find("jockey")` is null, every other element survives.
8. **Device:** load an old layout, then Edit Controls — no JCK.
9. **Acceptance:** no JCK in play, editor or palette; old layouts intact.
10. **Risks:** a player who used it loses the latch; rollback is the diff.
11. **Milestone:** `controls: JCK is gone`.

#### V71-T4 — No Skill Wheel row on CORNER and FREE KICK

1. **Objective:** the two set-piece controls do not offer Skill Wheel.
2. **Files:** `ControlEditPanel.kt` (`show()`'s `wheel.visibility`,
   `showSkillWheel()`, `showSetPieceWheel()`), the editor layout if the row is a
   member there.
3. **Current behaviour:** `SET_PIECE` shows the row, labelled Skill Wheel, and it
   opens the read-only set-piece list.
4. **Cause:** the condition treats both kinds the same.
5. **Fix:** `wheel.visibility = if (kind == TRICK) VISIBLE else GONE`; move the
   five sector names into the control's detail text (`set_piece_details` already
   exists), and keep `showSetPieceWheel()` for the details screen only.
6. **Dependencies:** none.
7. **Tests:** a pure predicate `offersSkillWheel(kind)` with CORNER/FREE KICK
   false and TRICK true, or a panel test.
8. **Device:** Edit Controls → CORNER has no Skill Wheel; TRICK unchanged;
   corner and free kick still send their commands in a match.
9. **Acceptance:** the row is absent for both set-piece controls; their input and
   the normal wheel are untouched.
10. **Risks:** the sector names become less discoverable; the detail text covers
    it.
11. **Milestone:** `controls: the set-piece wheels stop calling themselves skill wheels`.

#### V71-T5 — SET PIECE beside START, SELECT's size

1. **Objective:** the switch matches SELECT's 54 dp, sits immediately left of
   START, and overlaps nothing.
2. **Files:** `ControlLayout.kt` (the three `place(…)` calls), `LayoutSlots.kt`/
   `GestureCorridor` if a default is validated, `BuiltinLayout.kt`.
3. **Current behaviour:** 64 dp at `-352,-268`, far from START.
4. **Cause:** placed for the old list, never retuned with START/SELECT.
5. **Fix:** 54 dp, centred left of START with an 8 dp gap — keep SELECT at
   `centre-40`, move START to `centre+68`, put SET PIECE at `centre+6`; check the
   clearance against SELECT's right edge (`centre-13`) and the corridor checker.
6. **Dependencies:** U1 (both orientations) and T3 (no JCK nearby).
7. **Tests:** a geometry test on 16:9 and 20:9 windows: no two of
   SELECT/START/SET PIECE overlap, all inside the safe area, sizes equal.
8. **Device:** both orientations and three aspect ratios, plus an old saved
   layout (which keeps its own place and must still be editable).
9. **Acceptance:** same size as SELECT, immediately left of START, no overlap,
   the arm window unchanged.
10. **Risks:** a saved layout is **not** migrated — offer "Reset layout" rather
    than silently move a player's control. Rollback: the three coordinates.
11. **Milestone:** `controls: SET PIECE sits beside START at SELECT's size`.

#### V71-F1 — 120 FPS: configured cap, effective cap and measured rate

1. **Objective:** the panel tells three different facts apart, and 120 becomes a
   limit the engine can actually keep.
2. **Files:** `ActiveSettings.kt` (`fpsSwitch`, `fpsInForce`, `offeredLimits`),
   `GameActivity.kt` (`applyOptions()`, `requestedRefresh()`, the display
   listener), `ImageSettingsActivity.kt`, `QuickGraphics.kt`, `Prefs.fpsLimit`,
   `res/values*/strings.xml` (`active_summary`), `runtime/frame_rate.h`,
   `runtime/pacing.h`, `runtime/gpu/vulkan/presenter.cpp`, and the tests
   `ActiveSettingsTest`, `frame_pacing_test`.
3. **Current behaviour (verified):** selecting 120 stores `fpsLimit=120`; then
   `GameActivity` sends `PES17_FRAMEGEN=1` and `PES17_FPS_LIMIT=""`, so the
   native limiter never sees 120. The panel prints
   `fpsInForce(prefs.frameGeneration, routed.fpsLimit)`, which is 30 whenever
   frame generation is on — a player with frame generation on sees 30 while 120
   is selected, and a player with it off sees 120 while the run has no cap at
   all. `offeredLimits(panelSupports120)` hides the 120 row unless the panel
   reports 118-121 Hz.
4. **Cause:** 120 was implemented as a frame-generation output mode (A11/E7),
   and the panel reports the effective limit, not the selected one. The native
   "above 60" pacing path in `frame_rate.h`/`pacing.h` exists but is not fed.
5. **Proposed fix, two parts:** (a) the panel prints "selected 120 · cap none
   (frame generation) · measured 61" from `Prefs.fpsLimit`,
   `ActiveSettings.fpsSwitch` and `NativeBridge.nativeStats`; (b) owner decision
   on 120 — keep it as 2× output and rename it, or send
   `PES17_FPS_LIMIT=120` with frame generation off and let `frame_rate.h` pace
   it, with the measured rate beside it. Both are one line at the send site plus
   the panel string.
6. **Dependencies:** (a) none. (b) needs an engine whose above-60 pacing path is
   current; verify against v71's `.so` before claiming it.
7. **Tests:** `ActiveSettingsTest`: selected vs effective for 30/60/120 ×
   frame generation on/off; a payload test asserting the exact
   `PES17_FPS_LIMIT` string. `frame_pacing_test` covers 120 on 60/120 Hz panels.
8. **Device:** a 120 Hz phone: select 120, record the three numbers, the `gpu:`
   line and the real FPS; confirm the display mode chosen.
9. **Acceptance:** the panel never shows a number the engine did not get; the
   selected limit, the effective cap and the measured rate are all visible and
   distinct.
10. **Risks:** claiming 120 FPS on a device that cannot hold it. The panel shows
    the measured rate, never a promise. Rollback: the send site.
11. **Milestone:** `graphics: say what 120 means, and show what actually runs`.

#### V71-R1 — Regression, build and device pass

1. **Objective:** one build that carries U1–U4, T1–T5 and F1, tested.
2. **Files:** all of the above, plus `docs/IMPLEMENTATION_PROGRESS.md`,
   `PROJECT_HANDOFF.md`, `CHECKPOINT-RESUME.md`.
3. **Current behaviour:** n/a.
4. **Cause:** n/a.
5. **Plan:** JVM suite (`:app:testDebugUnitTest`), XML parse of every changed
   layout, `:app:assembleDebug -PprebuiltNative=…` with the v71 engine until a
   native rebuild is approved, APK hash recorded. A native rebuild only if C4
   changes C++, and then last, from the v68 checkpoint plus these changes.
6. **Dependencies:** all previous.
7. **Tests:** the existing JVM suite plus the new tests.
8. **Device:** the acceptance list of every task, plus the crash run.
9. **Acceptance:** suite green; the APK installs over v71 (same key, versionCode
   72); every acceptance item observed on a phone.
10. **Risks:** the engine rebuild is a multi-hour job on this machine; keep it
    separate and last. Rollback: the previous APK.
11. **Milestone:** `v72: the field report fixes`.

### 11.8 Order of work

- **Now, no code:** C1 (evidence) and C3 (v70 A/B) — owner, in parallel.
- **Then, in parallel:** U1, U2, U3, T1, T2, T3, T4 (independent, app-side
  only); U4 after U2 (same layouts); T5 after U1 and T3 (geometry and
  neighbours); F1(a) any time, F1(b) after the owner decides what 120 means.
- **Sequential:** C2 after C1; C4 after C1, C2 and C3; R1 last.
- **Native rebuild:** only for C2/C4, and only after approval.

### 11.9 Approval gate

Nothing in this section is implemented. The first task after approval is
**V71-U1 (portrait main menu)** — smallest change, no native code, and it
unblocks V71-T5's geometry check. The crash work starts with **V71-C1**, which
needs the owner's phone, not this repository.

### 12. Three-APK comparison, the working v64 reference, and v72 (2026-12-12)

This section replaces the guesses in 11.6 with a measured comparison. It also
records the build that was made and what is still unproven.

#### 12.1 The three artefacts, as retrieved and hashed

| | A — ours, v71 | B — competitor | C — ours, working |
|---|---|---|---|
| File | `pes17-tfix22-v71-driver-management.apk` (GoFile `OwmO2NAj`) | `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` | `app-debug-7.apk` |
| Size | 59,144,171 B | 134,399,798 B | 58,994,653 B |
| SHA-256 | `9d0be6c4fce3901720f6b10b95c6025b248bff551dd4efc76b0c93ee9ab58700` | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` | `7cc76a5996d2da31ccc0f69d5cc385cb454ed8867881d9be18a8cb852db0fc98` |
| Package | `com.pes2017.recomp` | `com.pes2018.port` | `com.pes2017.recomp` |
| versionName / code | `V0.3.0-drivers` / 71 | `1.0-06.12.1803` / 489243 | `V0.2.6-native` / 64 |
| minSdk / target | 26 / 35 | 28 / 35 | 26 / 35 |
| ABIs | arm64-v8a | arm64-v8a | arm64-v8a |
| Native libs | `libpes17.so` 139,601,520 B, `libc++_shared.so`, `libarchive-jni.so`, `libhook_impl.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, `libmain_hook.so` | `libmain100.so` 118,544,552 B, `libmain105.so` 120,577,816 B, `libarchive-jni.so`, `libhook_impl.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, `libmain_hook.so` (no `libc++_shared`: static STL) | `libpes17.so` 139,504,560 B, `libc++_shared.so`, `libarchive-jni.so` |
| Engine hash | `df1797e2d8c179ff9d34cf5de1aa642db23b3daf71e6321b256dd3f41bbc4c03` | n/a (two engines, runtime choice) | `c9e9f427f01adc705de7e77cd0e9bbb5997f9bfdfedeaf58515b0ff4cd86c53f` |
| Build ID | `096cf3e3…` | — | `0c276fa1…` |
| Orientation | 5 activities `sensorLandscape` | 5 activities `sensorLandscape` | `sensorLandscape` |

C is not an unknown build. It is the engine `tools/engine_pin.sh` names:
`ENGINE_COMMIT=6a334a9`, `ENGINE_APK_SHA256=7cc76a59…`, `ENGINE_SO_SHA256=c9e9f427…`.
Commit `6a334a9` ("Add the SoC temperature limit and record the tfix22 execution
state") is an **ancestor of HEAD** in this repository, so the source of the
working engine is available locally. That is the strongest fact in this
investigation: the working and crashing builds differ by **7 commits that
touched native files**, not by an unknown branch.

#### 12.2 The native commits between the working engine and v71

`git log 6a334a9..HEAD -- runtime CMakeLists.txt`:

| Commit | Subject | Rendering weight |
|---|---|---|
| `418f0dd` | Restore the driver loader, finish E1, E2, E6, E7, E9, E10 | driver import, device features |
| `1b4c873` | E4: free render targets after their frames, not under them | **deferred destruction of images, views, framebuffers** |
| `559c600` | E3 and E5: protect the crowd atlas, skip the sun shadow pass | **crowd atlas, depth resources** |
| `78dd925` | Texture descriptors follow the device's limits | **descriptor sets and pools** |
| `096f0ee` | Sample BC natively everywhere, name a render target the device cannot hold | **BC decode, target limits** |
| `d93c9c2` | Ship the v69 engine: build the apk with the relinked runtime | relink only |
| `61467f3` | Implement universal GPU driver management | driver import, hooks inside `libpes17.so` |

#### 12.3 The engine delta, measured on the shipped binaries (C → A)

Read from the dynamic symbol tables (725,452 `FUNC` symbols in C, 725,457 in A;
535 symbols changed size, 40 only in C, 41 only in A).

* **Every** `Java_com_pes2017_recomp_*` export exists in **both** (52 of 52, same
  names). The JNI surface did not change, so an engine can be exchanged between
  the two apps.
* New in A: `renderer::detail::FlushRetired`, `FlushAllRetired`,
  `EndFrameForRetire`, `RetireReport`, `ClearSunShadow`, `SunShadowOff`,
  `CrowdFrames`, `pipeline::TextureSlots`, `NoteTextureSlots`,
  `HighestTextureSlots`, `match::NoteFlow`, and the adrenotools hooks
  (`HookImplParams`, `adrenotools_mem_gpu_allocate`,
  `adrenotools_validate_gpu_mapping`).
* Gone from A: `CrowdSkipped`, `IsCrowdShader`, and the bundled `unw_*`
  unwinder (A links the platform one).
* Largest changed functions: `TextureSetFor` 6,456 → 10,360 B; `renderer::Draw`
  13,256 → 14,544; `detail::Sample` 312 → 1,552; `bc::Decompress` 5,784 → 6,796;
  `DecodeToRgba` 1,520 → 2,260; `textures::DescriptorSet` 2,904 → 2,260 (it got
  smaller because the slot count is now passed in); `pipeline::CreateDevice`
  7,244 → 8,068; `renderer::Initialise` 7,220 → 7,912; `EnsurePipeline` 484 → 1,308.
* NEEDED libraries are identical in both. Compiler flags, toolchain and the
  `-O2 -DNDEBUG` set are the same in the two build trees.

So the crash sits in one of: deferred destruction (E4), crowd atlas/sun shadow
(E3/E5), descriptor limits, BC decode and target naming, or the new in-engine
driver hooks. Nothing else in the renderer changed.

#### 12.4 The competitor, as a secondary reference

`com.pes2018.port` ships **two** engines (`libmain100`, `libmain105`) and picks
one at run time; both are ~120 MB, statically linked, and loaded through the same
adrenotools hook set our v71 now carries. Its own log line names what it uses:
`BC %d ASTC %d (HDR %d) ETC2 %d aniso %d; timeline %d sync2 %d dynRendering %d`.
It **requires dynamic rendering** and refuses a device without Vulkan 1.3 or
`VK_KHR_dynamic_rendering` ("experimente um driver customizado (Turnip) se a GPU
for Adreno"). It uses timeline semaphores and synchronization2, a classic render
pass otherwise (`create_renderpass2`, `depth_stencil_resolve`), YCbCr conversion,
`VK_GOOGLE_display_timing`, and no `present_wait`/`present_id`.

Transferable: nothing that fixes a fence that never retires. Its Adreno advice
(a custom driver) is a workaround, not an engine fix, and its guest is PES 2018,
so its resource sizes, its descriptor counts and its frame pacing do not describe
our guest. Classification: **4 (unverified, needs device testing)** for its
feature checks; **3 (PES 2018 dependent)** for its renderer settings.

#### 12.5 What the evidence supports about the Kick Off stall

The log excerpt shows the guest's own pacing running (`pacing: 0 swaps in the
last 600 blanks` repeats) while no frame is presented, one D3D fence line
(`issued 7 > retired 1`), and `android: paused` at the end. The renderer stopped
producing presents within the first frames of Kick Off; the guest then waited.

Ranked, with what the three-way comparison now adds:

| # | Hypothesis | Support now | Against |
|---|---|---|---|
| H1 | Renderer thread blocked forever in a wait, so nothing is queued | E4 added deferred destruction and two new waits around retire/upload; a wait on a fence that is never signalled is silent | the two frame-slot waits are bounded (2 s, then 5 s, then an error line) and no such line is in the excerpt |
| H2 | BC software decode at Kick Off on this Adreno | HUD says `CPU Decompress (Mali Fallback)`; `bc::Decompress`/`DecodeToRgba`/`Sample` all grew; Kick Off is where the stadium load starts | a decode marathon is slow, not permanent; 0 swaps for 30 s is long for a load |
| H3 | Use of a retired render target hangs the GPU | E4 is the biggest structural change and frees images the GPU may still read on a driver with weak tracking; a hung context retires no fence | no `[e]`, no kgsl line in the excerpt; a hang usually produces validation or driver noise |
| H4 | Native crash after the last line | — | `android: paused` is a lifecycle callback, which a dying process rarely logs |
| H5 | ANR while the render thread was stalled | 30 s with no swap is an ANR shape | no ANR line in the excerpt |
| H6 | Driver hooks hijack allocations on this phone | A is the first build with `adrenotools_*` inside the engine; the phone may hold a v69/v70 driver selection | the run reports profile `none`; the hooks are inert unless a package is selected |

**No root cause is confirmed.** The two decisive experiments are on the phone:
1. install `v72` below and run Kick Off (it carries the proven working engine);
2. if it works, install `apks/v68` and `apks/v69` in turn, which brackets E3/E4/
   E5 (v68) against the BC/descriptor work and the relink (v69).

#### 12.6 What was shipped, and why it is evidence-based

The engine in **C** is the last one measured to run Kick Off on this Adreno 830,
its JNI surface is identical to v71's, and its source is commit `6a334a9` in this
repository. The app in v71 is newer but changes no native interface. So the
smallest correct change that the evidence supports today is to **package the
proven engine with the current app**:

* `release/pes17-tfix22-v72-known-good.apk`, 59,090,329 B,
  SHA-256 `6ef49194543e6ea455fcf5aad3f08803f0fe2d2f70b131bcb5faccb41fdbf331`,
  versionCode 72, versionName `V0.3.1-known-good`.
* Inside: `lib/arm64-v8a/libpes17.so` =
  `c9e9f427f01adc705de7e77cd0e9bbb5997f9bfdfedeaf58515b0ff4cd86c53f` (C's
  engine, byte for byte), `libc++_shared.so` from C, no hook libraries.
* Built with `-PprebuiltNative`, so no native source was rebuilt for it.

What it costs, stated plainly: the v71 driver-management page is present but
**inert** — the v64 engine has no adrenotools hooks, so an imported package
cannot load. Rendering is the v64 renderer, so the E1–E10 work and the BC
changes are not in it. This is a working-game build, not a merge.

Rollback: install v71 again (versionCode 71 < 72, so uninstall first, or keep the
app's own save backup).

#### 12.7 The 120 FPS option is removed

Task V71-F1 (was "separate task"), done app-side, independent of the crash fix:

* `GraphicsOptions.FPS_LIMIT` = `30, 35, 40, 45, 50, 55, 60` (120 gone).
* `ImageOptions.FRAME_RATES` = `30, 60`; `aboveConsoleRate` deleted.
* `ActiveSettings.HIGH_RATE`, `offeredLimits`, `panelSupports120` deleted;
  `fpsSwitch` no longer has the 120 branch.
* `GameActivity`: the 118–121 Hz display listener, `panelSupports120`, the 120
  refresh request and the 120 compositor hint are deleted; the `FRAMEGEN` and
  `PES17_FPS_LIMIT` writes no longer treat 120 as a second output path.
* `QuickGraphics`: the row walks `GraphicsOptions.FPS_LIMIT`; no panel test.
* IMAGE page: the `image_fps_120` button and its layout block are gone; the hint
  names 30 and 60 only.
* `Prefs.fpsLimit` reads a stored value above 60 as **60** and stores 60 on the
  next write, so an old saved 120 cannot come back.
* Kept: frame generation (its own switch, 30 → 60, an independent use), every
  other limit, the native limiter and pacing.
* Tests: `GraphicsOptionsTest`, `ImageOptionsTest`, `ActiveSettingsTest`,
  `GpuSettingsTest`, `MainMenuReachabilityTest` updated; the whole suite passes
  (867 tests, 0 failures).

#### 12.8 What is still open

1. **Device run of v72.** Only a phone can show Kick Off reaching a rendered
   frame. Until then this is a static, hash-verified package, not a confirmed fix
   on Adreno 830.
2. **A native fix, not an engine swap.** The toolchain and the intact vc68
   checkpoint were recovered and verified here (12.9), so a narrow source fix can
   be built; it needs ~50 minutes of compile on 4 cores and a device run after.
3. **Driver import in a v64-engine build** is inert. Re-enable it with the native
   fix, not by copying hook libraries into this package.

#### 12.9 Checkpoint and toolchain, as verified in this session

* `https://gofile.io/d/i6lX1EG3` → `pes17-tfix22-checkpoint-2026-12-11-vc68.tar.zst`,
  910,975,399 B, SHA-256
  `6a4a3d12bfc382380a50633362e7e8a4e027a46f3bdbfaca8996da88980ef7c9`,
  `zstd -t` clean, 4,060,334,080 B of content, 16,152 entries. `storage.to`
  `lOqczFxS6` answers **403** and was not used.
* Inside, verified: `engine/libpes17.so` `b9b8c1c0…` (v68),
  `engine/libppc_recomp.a` `5897de52…`, `apk/app-debug.apk` `25e3d805…`.
* Locally installed for the build: Temurin JDK 17.0.21, Android SDK
  platform-35 / build-tools 35.0.0, NDK r28c, CMake 4.5.1, Ninja 1.13.2, under
  `.toolchain/`. `pes/default.xex` (`b914ec9a…`) was restored for CMake.
* The archived `build-android/` tree was moved to this workspace by rewriting its
  recorded paths; `ninja` still wants a full rebuild (1,669 edges) because its
  dependency log was cut when the tree was archived, so an incremental relink
  from it was not used for v72.
