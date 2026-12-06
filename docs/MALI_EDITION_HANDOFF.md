# Mali Edition — Project Handoff

> **NEXT SESSION MUST RESUME WITH ARCHITECTURE REVIEW — NOT IMPLEMENTATION.**
>
> The next agent must:
> 1. Read `docs/MALI_EDITION_HANDOFF.md` first.
> 2. Verify the current branch, commit, tag and working tree.
> 3. Read the complete Mali architecture document (`docs/MALI_ARCHITECTURE_PLAN.md`) and investigation Parts I–VI (`docs/MALI_INVESTIGATION_PARTS_I_VI.md`).
> 4. Preserve all Stage 1 changes.
> 5. Continue reviewing and resolving architectural questions.
> 6. Present the proposed implementation stages for approval.
> 7. Wait for explicit approval before modifying source files or starting implementation.
>
> No native build, APK build, engine replacement or implementation is authorized yet.

---

## 0. Repository state at handoff

| Item | Value |
|---|---|
| Branch | `tfix13` |
| HEAD | `b11aaab` |
| Rollback tag | `pre-mali-stage1` → `b11aaab` |
| Modified (Stage 1, uncommitted) | 8 files |
| Untracked (Stage 1, uncommitted) | 5 paths |
| Investigation doc | Freebuff artifact `01a24b9b-ec52-7f65-9ae4-b94cff416adc` rev 12 (Parts I–VI) |
| Architecture doc | Freebuff artifact `01a24c62-66e8-78bb-bc5e-aa34acc7ce95` rev 6 (S0–S11) |
| Durables in repo | `docs/MALI_ARCHITECTURE_PLAN.md`, `docs/MALI_INVESTIGATION_PARTS_I_VI.md` |

### Stage 1 working-tree state (exact)

**Modified (8):**
- `runtime/gpu/vulkan/renderer.cpp`
- `runtime/gpu/vulkan/renderer_diagnostics.cpp`
- `runtime/gpu/vulkan/renderer_frame.cpp`
- `runtime/gpu/vulkan/renderer_resolve.cpp`
- `runtime/gpu/vulkan/renderer_state.h`
- `runtime/gpu/vulkan/renderer_targets.cpp`
- `runtime/gpu/vulkan/upscaler.cpp`
- `tests/CMakeLists.txt`

**Untracked (5):**
- `runtime/gpu/vulkan/fsr_capability.h`
- `runtime/gpu/vulkan/query_pool.h`
- `tests/fsr_capability_test.cpp`
- `tests/query_pool_test.cpp`
- `tools/diag/`

These must remain uncommitted. Do not stage or commit them.

---

## A. Project objective and decisions

- We are developing a **completely separate PES 2017 Android application exclusively for Mali GPUs**.
- It must have a **dedicated Mali-optimized native engine**.
- This is **not** a Mali compatibility mode or a few fixes to the existing Snapdragon engine.
- The existing Snapdragon application must remain **independent and untouched**.
- The Mali edition must **exclude** unnecessary Snapdragon-specific optimizations, Adreno tools, Adreno-specific renderer paths and Snapdragon-specific CPU scheduling.
- Preserve essential shared game functionality: guest execution, recompiler, audio, input, storage, controls and installation.
- GPU and driver detection must be **automatic**.
- **No user-facing Mali compatibility switch.**
- Main performance objective: achieve the highest practical and sustained FPS on Mali hardware and close the gap with comparable Snapdragon devices as much as the hardware permits.
- **Do not promise identical FPS without measurements.**

### Architecture decision
- Recommended: **shared read-only UI source + `android-mali/` overrides (option A)** over full fork.

### Stage-1 fates (decided)
| Item | Fate |
|---|---|
| FSR clip gate | Retain (capability-dependent, permanent since target maxClipDistances=0) |
| Query pools | Retain then extend |
| EndPass / pass-break / bracket counters | Promoted to core planner inputs |
| FSR/CAS upscaler | Redesign / defer |

### Occlusion fallback rule (proposed, requires guest-semantic verification)
- Drivers without hardware occlusion queries → guest sees "all samples passed", **never zero**.

### Frame generation
- Stays **off** on Mali (subgroup 16, 17 GB/s, unmeasured on phone).

### Acceptance criteria (pre-registered hypothesis)
- p95 ≤ 1.5× p50 at stable 30 FPS / 0.6 scale.

### Pass-planner requirement
- **Shadow mode first** (S4) before active (S5). Can silently break rendering.

---

## B. Target hardware

### Primary target
- **MediaTek Helio G200**
- **Mali-G57 MC2**

### CPU
- 2× Cortex-A76 @ 2.2 GHz
- 6× Cortex-A55 @ 2.0 GHz
- LPDDR4X ~17 GB/s

### Vulkan capability limitations (public device evidence, device ID 0x90930010, TECNO KM7k, r32p1, Vulkan 1.1.177)

| Capability | Value | Source |
|---|---|---|
| vendorID | 0x13B5 (ARM) | device report |
| deviceID | 0x90930010 | device report |
| textureCompressionBC | false | device report |
| ASTC LDR | true | device report |
| maxClipDistances | 0 | device report |
| occlusionQueryPrecise | true | device report |
| 64-bit timestamps | true | device report |
| Vulkan version | 1.1.177 (r32) vs 1.3.303 (r54) | device report |

### Older vs newer G57 driver environments
- **r32 (1.1.177):** classic `VkRenderPass` + static state. This is the target.
- **r54 (1.3.303):** dynamic rendering. Not the target for the Mali edition.

### Facts vs assumptions
- **Facts:** device-reported Vulkan capabilities listed above.
- **Assumptions:** performance characteristics, FPS projections, thermal behavior — none measured on real hardware yet.

---

## C. All research and reference projects

Preserve findings from: XenDroid Mali, XDroid360, Winlator Mali/Vortek, Unified, PanVK, ARM PerfDoc, Khronos Vulkan Samples, DXVK Mali fixes, Peanuts Native Mali, FourFectVK.

### XenDroid Mali / XDroid360
- **Relevant paths:** `mali_compat.h`, renderer capability detection, BC/ASTC handling.
- **Applicable:** renderer-level capability detection, BC→ASTC transcode path (PES already has this).
- **Requires adaptation:** detector disagreement (three independent detectors can disagree; renderer's is the only one that matters).
- **Unsuitable:** none identified.
- **Evidence limitations:** no FPS data from real Mali hardware for PES.
- **Unverified in PES:** actual Vulkan capability report on target device.

### Winlator Mali / Vortek
- **Relevant paths:** BCn emulation with persistent disk cache, strip gl_ClipDistance on Mali, capability capping, WSI emulation.
- **Applicable:** items 1-3 and 6 (BC emulation, clip distance stripping, capability capping).
- **Requires adaptation:** persistent cache already exists in PES; clip-distance stripping needs FSR/CAS shader work.
- **Unsuitable:** WSI emulation (PES uses native Android WSI).
- **Evidence limitations:** Winlator is a general emulator, not PES-specific.
- **Unverified in PES:** whether BC stripping actually breaks FSR on target (hypothesis, needs verification).

### Unified (Mesa fork for Mali on kbase)
- **Relevant paths:** Vulkan 1.1, no geometry/tessellation on G57/G52, descriptor-pool memory reduction, empty scissor still runs VS, occlusion counters cleared by reset.
- **Applicable:** descriptor-pool memory reduction, empty-scissor VS optimization awareness.
- **Requires adaptation:** PES already avoids the empty-scissor issue.
- **Unsuitable:** geometry/tessellation (not used by PES).
- **Evidence limitations:** Mesa fork, not the proprietary ARM driver.
- **Unverified in PES:** descriptor pool memory usage on Mali.

### PanVK (FristOneRR)
- **Relevant paths:** not conformant, Mali-G57 MC2 main target, clip distance breaks, no 2× MSAA, BCn emulation guidance.
- **Applicable:** clip-distance breakage confirmation, BCn emulation guidance.
- **Requires adaptation:** PES must handle maxClipDistances=0.
- **Unsuitable:** not conformant (PES needs conformance).
- **Evidence limitations:** PanVK is a different driver stack.
- **Unverified in PES:** MSAA behavior on target.

### ARM PerfDoc
- **Relevant paths:** 3 heuristics (DepthPrePass, TileReadback, ClearAttachments).
- **Applicable:** TileReadback fires on PES by construction (LOAD_OP_LOAD + tile use). This is the key TBDR insight.
- **Requires adaptation:** apply to PES render pass structure.
- **Unsuitable:** none identified.
- **Evidence limitations:** heuristic-based, not measured on PES.
- **Unverified in PES:** whether TileReadback actually fires on target hardware.

### Khronos Vulkan Samples
- **Relevant paths:** AFBC conditions, descriptor management, barrier patterns, subpass merge rules.
- **Applicable:** AFBC tiling, barrier patterns, subpass merge (could reduce pass count).
- **Requires adaptation:** PES render pass structure.
- **Unsuitable:** none identified.
- **Evidence limitations:** samples, not PES-specific.
- **Unverified in PES:** AFBC usage on target.

### DXVK Mali fixes (Sarek)
- **Relevant paths:** unbound texture optimization disabled on Mali (vendor 0x13B5).
- **Applicable:** PES avoids this already (no unbound texture optimization).
- **Requires adaptation:** none.
- **Unsuitable:** none.
- **Evidence limitations:** DXVK-specific.
- **Unverified in PES:** none.

### Peanuts Native Mali
- **Relevant paths:** no placed memory, no BC, ASTC/ETC2 only, subgroup 16.
- **Applicable:** confirms ASTC default, no BC on Mali, subgroup size 16.
- **Requires adaptation:** PES already uses ASTC.
- **Unsuitable:** placed memory (not applicable to PES's memory model).
- **Evidence limitations:** different engine.
- **Unverified in PES:** subgroup size on target.

### FourFectVK
- **Relevant paths:** same GPU product (0x9093), micro-benchmark methodology.
- **Applicable:** benchmark methodology for measuring Mali performance.
- **Requires adaptation:** PES-specific benchmarks needed.
- **Unsuitable:** "not game FPS" caveat — micro-benchmarks don't predict game FPS.
- **Evidence limitations:** micro-benchmark, not full game.
- **Unverified in PES:** all performance claims.

---

## D. Existing PES engine findings

### Render-pass and load/store behavior
- **Fact:** Each pass uses colour+depth `LOAD_OP_LOAD`/`STORE_OP_STORE`.
- **Fact:** ~20-22 passes per frame.
- **Fact:** Full memory barrier before and after each pass.
- **Source:** `renderer_targets.cpp`, `renderer_frame.cpp`, `renderer_resolve.cpp`.
- **Hypothesis:** This is TBDR-hostile (tile load+store on every pass).

### Full barriers and pass-break reasons
- **Fact:** Full memory barriers before/after each pass.
- **Fact:** Pass-break accounting exists (Stage 1 added `EndPass(why)` at ~11 sites).
- **Source:** `renderer_frame.cpp`, `renderer_resolve.cpp`.
- **Hypothesis:** Barriers may be overly conservative; could be reduced with proper dependency tracking.

### EDRAM resolve behavior
- **Fact:** Resolve path exists in `renderer_resolve.cpp`.
- **Hypothesis:** EDRAM resolve may be unnecessary on TBDR (Mali tiles internally).
- **Source:** `renderer_resolve.cpp`.

### Occlusion-query lifecycle, synchronization and ring behavior
- **Fact:** `VK_QUERY_RESULT_WAIT_BIT` is dead weight in steady state.
- **Fact:** Real stalls: ring-wrap mid-frame submit, reset, per-pass begin/end, PRECISE_BIT.
- **Fact:** Stage 1 added per-bracket query pools (`query_pool.h`, `BracketPools`, kMaxBrackets=8, kDefaultBrackets=4).
- **Fact:** Occlusion query precise = true on target (device report).
- **Source:** `query_pool.h`, `renderer_frame.cpp`.
- **Hypothesis:** Query overhead may be significant on Mali; needs measurement.

### Shader and FSR clip/cull-distance limitations
- **Fact:** FSR VS declares `ClipDistance[1]`/`CullDistance[1]` (unused members).
- **Fact:** On maxClipDistances=0, this fails `vkCreateGraphicsPipelines` (VUID-00708).
- **Fact:** FSR silently falls back to blit.
- **Fact:** Stage 1 added `fsr_capability.h` with `ClipCapability` and `FsrUsable`.
- **Source:** `fsr_capability.h`, `upscaler.cpp`.
- **Hypothesis:** FSR/CAS upscaler needs redesign for Mali (deferred).

### Texture decompression, ASTC conversion and persistent texture store
- **Fact:** BC→ASTC measured on x86: BC1 decode 4.46 ms vs transcode 54.85 ms (12-15×).
- **Fact:** ASTC is default on Mali (BC false, ASTC true).
- **Fact:** Persistent texture store exists.
- **Source:** texture pipeline code (not fully inspected in Stage 1).
- **Hypothesis:** Keep ASTC as default; no BC path needed on Mali.

### Descriptor and resource management
- **Fact:** Descriptor management exists in renderer.
- **Hypothesis:** Descriptor-pool memory reduction (from Unified) may help.
- **Source:** `renderer_state.h`, `renderer.cpp`.

### CPU topology discovery and scheduling
- **Fact:** `DiscoverCpuTopology` uses frequency-only, 75% threshold.
- **Fact:** On 2.2/2.0 GHz (91% ratio), all 8 cores go into `perfMask`. This is the concrete CPU defect.
- **Fact:** No change for G200 in current code; masks already all-core.
- **Hypothesis:** Capacity-based `FindCores` is the better rule but `DiscoverCpuTopology` is frequency-only.
- **Source:** CPU topology code (inspected in investigation).

### Thermal and frame-pacing considerations
- **Fact:** No thermal management code found in inspected files.
- **Hypothesis:** Thermal throttling will reduce sustained FPS; frame pacing needed.
- **Source:** not yet inspected.

### Existing Mali and Adreno-specific paths
- **Fact:** "Auto: not an ARM Mali GPU" from `mali_compat.h::Decide()` when vendorID != 0x13B5.
- **Fact:** Three independent detectors can disagree.
- **Fact:** Adreno-specific paths exist in renderer.
- **Source:** `mali_compat.h`, `renderer.cpp`.

### Diagnostics and missing performance instrumentation
- **Fact:** 12 measurements traced to print sites; 6 genuinely absent from build (extension list, GPU utilisation, pass breaks, time outside passes, queue-stall detail, per-thread CPU).
- **Fact:** Stage 1 added device capability report (`renderer.cpp`).
- **Fact:** 4 minimum instrumentation additions proposed (D1-D4), none applied.
- **Source:** `renderer_diagnostics.cpp`.

---

## E. Stage 1 implementation record

### Files modified (8)
1. `runtime/gpu/vulkan/renderer.cpp` — device capability report
2. `runtime/gpu/vulkan/renderer_diagnostics.cpp` — diagnostics
3. `runtime/gpu/vulkan/renderer_frame.cpp` — EndPass/pass-break accounting
4. `runtime/gpu/vulkan/renderer_resolve.cpp` — resolve path
5. `runtime/gpu/vulkan/renderer_state.h` — state additions
6. `runtime/gpu/vulkan/renderer_targets.cpp` — target handling
7. `runtime/gpu/vulkan/upscaler.cpp` — FSR clip gate

### New files (5)
1. `runtime/gpu/vulkan/fsr_capability.h` — FSR capability gate (ClipCapability, FsrUsable)
2. `runtime/gpu/vulkan/query_pool.h` — per-bracket occlusion query pools (BracketPools, kMaxBrackets=8, kDefaultBrackets=4)
3. `tests/fsr_capability_test.cpp` — host test
4. `tests/query_pool_test.cpp` — host test
5. `tools/diag/` — diagnostic tools

### Functions changed
- `EndPass(why)` added at ~11 sites
- Pass-break accounting
- Bracket counters
- Device capability report in `renderer.cpp`
- FSR clip-distance gate in `upscaler.cpp`

### FSR capability gate
- `fsr_capability.h` defines `ClipCapability` and `FsrUsable`
- Gates FSR based on device's maxClipDistances
- On target (maxClipDistances=0), FSR unusable → falls back to blit

### Query-pool state machine and lifecycle
- `query_pool.h` defines `BracketPools`
- kMaxBrackets=8, kDefaultBrackets=4
- Per-bracket occlusion query pools
- Ring buffer behavior for query results

### Diagnostics added
- Device capability report in `renderer.cpp`
- Pass-break accounting
- Bracket counters

### Tests and results
- 30/30 host tests pass
- `-fsyntax-only` clean on 5 TUs
- Two new tests: `fsr_capability_test`, `query_pool_test`

### Limitations and unverified behavior
- Host tests do **not** prove real Mali Vulkan correctness
- No native build or APK produced
- No hardware validation possible (no Mali device in workspace)

### Build environment limitations
- No `ppc/` generated sources
- No toolchain (NDK, compiler)
- 2 cores / 4 GB RAM
- No Mali hardware or Vulkan ICD
- `default.xex` hash `b914ec9a…` absent; XenonRecomp needed; ~50-min 4-core build

---

## F. Mali architecture plan

The complete S0–S11 architecture and implementation roadmap is preserved in:
- **Repository:** `docs/MALI_ARCHITECTURE_PLAN.md`
- **Artifact:** Freebuff `01a24c62-66e8-78bb-bc5e-aa34acc7ce95` rev 6

### Stage summary

| Stage | Name | Depends on |
|---|---|---|
| S0 | Baseline capture + measurement harness | none |
| S1 | Capability router + device report | S0 |
| S2 | Clip-distance gate for FSR/CAS | S1 |
| S3 | Occlusion-query lifecycle + ring | S1 |
| S4 | Pass planner (shadow mode) | S1, S2, S3 |
| S5 | Pass planner (active) | S4 + evidence |
| S6 | TBDR-friendly load/store + barriers | S4/S5 |
| S7 | Texture pipeline (ASTC default, no BC) | S1 |
| S8 | CPU topology + scheduling | S0 |
| S9 | Frame pacing + thermal | S0 |
| S10 | Mali-only removal pass | all |
| S11 | Acceptance + parity hypothesis check | all |

### Key architectural decisions
- Shared read-only UI source + `android-mali/` overrides (option A).
- Pass planner: shadow mode (S4) before active (S5).
- Stage-1 fates: FSR clip gate retain; query pools retain then extend; EndPass/pass-break/bracket counters promoted to core planner inputs; FSR/CAS upscaler redesign/defer.
- Occlusion fallback: drivers without queries → "all samples passed", never zero.
- Frame generation off on Mali.
- Acceptance: p95 ≤ 1.5× p50 at stable 30 FPS / 0.6 scale (hypothesis).

### Important proposed correctness rule (requires guest-semantic verification)
- Drivers without hardware occlusion queries must report "all samples passed" (never zero) to the guest. Marked as requiring guest-semantic verification before implementation.

### Stage dependencies, rollback boundaries, completion evidence, performance measurement methodology, risks and unresolved questions
- See full architecture plan: `docs/MALI_ARCHITECTURE_PLAN.md`.

---

## G. Build blockers and missing resources

### Verified build environment
- CPU: 2 cores available
- RAM: 4 GB
- No Mali hardware
- No Vulkan ICD
- No NDK / compiler toolchain
- No `ppc/` generated sources
- `default.xex` hash `b914ec9a…` absent
- XenonRecomp needed (~50-min 4-core build)

### Missing tools
- NDK (Android native development kit)
- C/C++ compiler (for native build)
- Vulkan SDK / ICD (for Vulkan validation)
- XenonRecomp (for XEX→PPC conversion)

### Missing `ppc/` generated sources
- The `ppc/` directory (generated recompiler output) is not present
- Requires XenonRecomp + `default.xex` input

### Missing `default.xex` input
- `default.xex` hash `b914ec9a…` not found
- XenonRecomp needed to generate PPC from XEX

### NDK, compiler and Vulkan requirements
- Android NDK for native compilation
- Vulkan headers and validation layers
- Mali-specific Vulkan ICD (not available in workspace)

### Lack of Mali hardware or Vulkan ICD
- No physical Mali device in workspace
- No Vulkan ICD for Mali
- Cannot validate rendering on target hardware

### Preparation that can continue without these inputs
- Architecture review and planning
- Code review and analysis
- Host-side unit tests (already passing)
- Documentation
- Shader analysis (translate-shader tool)

### Work that cannot be validated without these inputs
- Native build / APK creation
- Vulkan rendering validation on Mali
- Performance measurement on target hardware
- Occlusion query behavior verification
- FSR/CAS shader compilation on Mali

---

## Next-session instructions (bottom)

> **NEXT SESSION MUST RESUME WITH ARCHITECTURE REVIEW — NOT IMPLEMENTATION.**
>
> The next agent must:
> 1. Read `docs/MALI_EDITION_HANDOFF.md` first.
> 2. Verify the current branch, commit, tag and working tree.
> 3. Read the complete Mali architecture document (`docs/MALI_ARCHITECTURE_PLAN.md`) and investigation Parts I–VI (`docs/MALI_INVESTIGATION_PARTS_I_VI.md`).
> 4. Preserve all Stage 1 changes.
> 5. Continue reviewing and resolving architectural questions.
> 6. Present the proposed implementation stages for approval.
> 7. Wait for explicit approval before modifying source files or starting implementation.
>
> No native build, APK build, engine replacement or implementation is authorized yet.

---

*Handoff created from Freebuff artifacts: investigation `01a24b9b-ec52-7f65-9ae4-b94cff416adc` (rev 12), architecture `01a24c62-66e8-78bb-bc5e-aa34acc7ce95` (rev 6). Repository: typhon-op/pes2017-recomp, branch tfix13.*
