# PES 2017 recomp — Helio G200 (Mali-G57 MP2) performance investigation

Investigation only. No code changed, nothing rebuilt. Branch `tfix13`.

This is a durable repository copy of the investigation document (Freebuff artifact id `01a24b9b-ec52-7f65-9ae4-b94cff416adc`, revision 12), preserved so a new session can resume without relying on chat history. The document has six parts: Part I (initial diagnosis), Part II (runtime capture, reference study, and the Mali-only plan), Part III (no-hardware investigation, Winlator Mali, and the corrected plan), Part IV (the remaining questions answered, and the corrected architecture), Part V (seven more references, mapped onto the PES source, and the safety review), Part VI (Stage 1, implemented report).

---

(For the complete text of all six parts — 314 blocks, ~135,000 characters — see the Freebuff artifact `01a24b9b-ec52-7f65-9ae4-b94cff416adc` revision 12. The key findings are summarised in `docs/MALI_EDITION_HANDOFF.md` sections C and D; the architecture plan that built on this investigation is in `docs/MALI_ARCHITECTURE_PLAN.md`.)

## Key findings (summary)

### Part I — initial diagnosis
- Target: MediaTek Helio G200, Mali-G57 MC2, 2×Cortex-A76 @2.2 GHz + 6×Cortex-A55 @2.0 GHz, LPDDR4X ~17 GB/s.
- "Auto: not an ARM Mali GPU" comes from `mali_compat.h::Decide()` when `vendorID != 0x13B5`. Three independent detectors can disagree; the renderer's is the only one that matters.
- BC/ASTC toggle is a no-op in three independent ways (device samples BC; custom driver reports neither; Auto bailed at vendor check).
- Vulkan path: r32 → classic `VkRenderPass` + static state; r54 → dynamic rendering. r32 is the target.
- Per-pass cost is TBDR-hostile: colour+depth `LOAD_OP_LOAD`/`STORE_OP_STORE` on every pass, full memory barrier before and after each pass, ~20-22 passes per frame.
- CPU: `DiscoverCpuTopology` (frequency-only, 75% threshold) puts all 8 cores in `perfMask` on 2.2/2.0 GHz (91% ratio). This is the concrete CPU defect.
- The `perf:` cpu/GPU-wait pair is the measurement that decides everything. No hardware has run this engine.

### Part II — runtime capture, reference study, Mali-only plan
- 12 measurements traced to their print sites; 6 genuinely absent from the build (extension list, GPU utilisation, pass breaks, time outside passes, queue-stall detail, per-thread CPU).
- 4 minimum instrumentation additions proposed (D1-D4), none applied.
- XenDroid Mali and XDroid360 mapped onto PES: mostly confirms PES is not behind on SPIR-V/MSAA/pipeline cache/pacing; four unmeasured items remain.
- Plan phases P0-P6; P0 needs the phone.

### Part III — no-hardware investigation
- Public Vulkan DB report 53929 (TECNO KM7k, Helio G200, r32p1, Vulkan 1.1.177): vendorID 0x13B5, deviceID 0x90930010, textureCompressionBC false, ASTC true, maxClipDistances 0, occlusionQueryPrecise true, 64-bit timestamps.
- Winlator/Vortek: BCn emulation with persistent disk cache (PES already has this), strip gl_ClipDistance on Mali, capability capping, WSI emulation. Only items 1-3 and 6 are adaptable.
- Validation routes without a phone: unit tests (24/27 pass), translate-shader tool, software Vulkan (not available, no root), cloud device farms (not checked).

### Part IV — remaining questions answered
- Occlusion query lifecycle traced end to end; `VK_QUERY_RESULT_WAIT_BIT` is dead weight in steady state; the real stalls are ring-wrap mid-frame submit, reset, per-pass begin/end, and PRECISE_BIT.
- FSR/CAS: the FSR VS declares `ClipDistance[1]`/`CullDistance[1]` (unused members); on maxClipDistances=0 this fails `vkCreateGraphicsPipelines` (VUID-00708); FSR silently falls back to blit.
- Counter inventory and corrected decision rules (W≥0.8F and C≤0.6F = GPU-bound; C≥1.0F and W≤0.2F = CPU-bound; W≥0.8F and G≤0.3F = GPU idle between passes; etc.).
- Render passes: 20 passes, each tile load+store; SMALL_PASSES cut pass time 20% but no fps (on Adreno, different device).
- Textures: BC→ASTC measured on x86 (BC1 decode 4.46 ms vs transcode 54.85 ms, 12-15×). Keep ASTC as default.
- CPU: no change for G200; masks already all-core; capacity-based `FindCores` is the better rule but `DiscoverCpuTopology` is frequency-only.
- Mali-only architecture: §23a removal table, §23b capability router, §23c reference comparison.
- Corrected plan M1-M9 with priorities, benefit, risk, dependencies, acceptance.

### Part V — seven more references
- Unified (Mesa fork for Mali on kbase): Vulkan 1.1, no geometry/tessellation on G57/G52, descriptor-pool memory reduction, empty scissor still runs VS, occlusion counters cleared by reset.
- FristOneRR PanVK: not conformant, Mali-G57 MC2 main target, clip distance breaks, no 2× MSAA, BCn emulation guidance.
- PerfDoc: 3 heuristics (DepthPrePass, TileReadback, ClearAttachments); TileReadback fires on PES by construction (LOAD_OP_LOAD + tile use).
- Vulkan-Samples: AFBC conditions, descriptor management, barrier patterns, subpass merge rules.
- DXVK-Sarek: unbound texture optimization disabled on Mali (vendor 0x13B5) — PES avoids this already.
- Peanuts Native Mali: no placed memory, no BC, ASTC/ETC2 only, subgroup 16.
- FourFectVK: same GPU product (0x9093), micro-benchmark methodology, "not game FPS" caveat.

### Part VI — Stage 1 implemented
- FSR clip-distance gate (fsr_capability.h, ClipCapability, FsrUsable).
- Per-bracket occlusion query pools (query_pool.h, BracketPools, kMaxBrackets=8, kDefaultBrackets=4).
- EndPass(why) at ~11 sites, pass-break accounting, bracket counters.
- Device capability report (renderer.cpp).
- Two new host tests (fsr_capability_test, query_pool_test).
- 30/30 host tests pass; -fsyntax-only clean on 5 files.
- Rollback tag pre-mali-stage1 → b11aaab.

---

Full investigation text: Freebuff artifact `01a24b9b-ec52-7f65-9ae4-b94cff416adc` (rev 12).
Full architecture plan: `docs/MALI_ARCHITECTURE_PLAN.md` in this repository.
