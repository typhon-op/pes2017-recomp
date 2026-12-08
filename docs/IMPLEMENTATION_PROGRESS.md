# PES 2017 Android — Implementation Progress Tracker

**Read this file first in every session. It is the single source of truth for state.**

Last updated: 2026-12-08 (planning final review + commit)
Document version: 2

---

## 1. Overall status

| Field | Value |
|---|---|
| Project state | **PLAN_READY — AWAITING_USER_IMPLEMENTATION_APPROVAL** |
| Implementation started | **No** |
| Current phase | — (pre-P0) |
| Current task | — |
| Next task | **P0-T01** (re-pin the engine) — only after explicit approval |
| Branch | `freebuff/c9f03414292961fa20dc6a96` |
| HEAD | `257934d` ("Add Mali Edition project handoff documentation") |
| Working tree | planning documents only (`docs/IMPLEMENTATION_HANDOFF.md`, `docs/IMPLEMENTATION_TASKS.md`, this file); no source changes |
| Builds | none run this session |
| Tests | none run this session |
| Release | none |

**Implementation approval status:** **Not given** — plan is ready; no P0 or implementation may start until the owner explicitly approves.

**Approval gate:** no implementation, build, commit or push until the owner explicitly approves the plan. Approval has **not** been given.

---

## 2. Milestones

| Milestone | State | Evidence |
|---|---|---|
| Investigation (competitor architecture, PES 2017 target, licensing) | **Complete** | `docs/IMPLEMENTATION_HANDOFF.md` §2, §11 |
| Corrected handoff (19 sections) | **Complete** | `docs/IMPLEMENTATION_HANDOFF.md` |
| Task breakdown P0–P11 (41 tasks) | **Complete** | `docs/IMPLEMENTATION_TASKS.md` |
| Plan validation | **Complete — 4 internal inconsistencies found and fixed** (see §7) | this file, §7 |
| P0 — baseline and pin | **Blocked on approval** + G95 evidence | none |
| P1–P11 | **Not started** | none |

---

## 3. Phase status

| Phase | Tasks | State |
|---|---|---|
| P0 Baseline, pin, attribution | T01–T04 | blocked (approval + G95 evidence) |
| P1 Shell skeleton | T01–T04 | pending |
| P2 Imagem | T01–T03 | pending |
| P3 Capability router + profile DB | T01–T05 | pending |
| P4 GPU/Driver | T01–T03 | pending |
| P5 Controles hub, editor, left stick, layouts | T01–T05 | pending |
| P6 Migration | T01–T03 | pending |
| P7 HUD, background, locales, licences | T01–T04 | pending |
| P8 In-match cohesion | T01–T02 | pending |
| P9 Device matrix and tuning | T01–T03 | pending |
| P10 Packaging | T01–T03 | pending |
| P11 Rollout and rollback | T01–T02 | pending |

Task detail: `docs/IMPLEMENTATION_TASKS.md`. Do not restate it here; record state and evidence.

---

## 4. Completed tasks and evidence

None. No task has been executed.

---

## 5. Blocked tasks

| Task | Blocked on |
|---|---|
| P0-T01 | owner approval |
| P0-T02 | P0-T01 |
| P0-T03 | owner supplying G95 evidence (see §9) |
| P0-T04 | P0-T01, T02, T03 |
| everything after P0 | P0 completion |

---

## 6. Decisions log (do not reopen without new evidence)

| # | Decision | Rationale | Recorded |
|---|---|---|---|
| D1 | Keep AOT guest execution; no dynamic executor | Competitor advertises static recompilation (`docs/IMPLEMENTATION_HANDOFF.md` §2); Xenia has no ARM64/Android backend; new core = 8–12 engineer-months with compatibility risk | planning |
| D2 | Adopt the competitor's launcher/UX and compatibility layer, not their binaries | No licence; wrong title's guest code | planning |
| D3 | Preserve the touch system by relocation, never rewrite | Requirement; their editor is a strict subset | planning |
| D4 | No title-update machinery, no in-app game download | PES 2017 1.00 target; we do not distribute the game | planning |
| D5 | Layout/prefs formats frozen; shell keys additive | Downgrade safety | planning |
| D6 | Profile data lives in JSON, not code | Data-only emergency updates | planning |
| D7 | P0 gates all measurement-dependent work | Unattributed baselines invalidate later claims | planning |

---

## 7. Validation findings (this session)

Verified against the repository and corrected in the handoff/tasks:

1. **JNI count was wrong.** `grep -c "PES17_NATIVE("` returns 52 because it matches the `#define` at `runtime/android/jni.cpp:261`. The real number is **51**; Kotlin declares **46**; the five C++-only natives are `nativeInviteFriends`, `nativeLanPeers`, `nativeLanPeerNames`, `nativeLanJoinPeer`, `nativeApplyTu6`.
2. **Input count was wrong.** The input block is **14** entry points (jni.cpp:607–713), not 13. **11** belong to the touchscreen system, **3** to physical gamepads.
3. **Test count was wrong.** There are **58** test files in `android/app/src/test/java/com/pes2017/recomp/`, not 61.
4. **Locale arithmetic was wrong.** The app ships 8 languages (`values`, `ar`, `es`, `fr`, `hi`, `id`, `pt-rPT`, `ru`); the competitor ships 9 (pt, en, es, fr, it, de, ru, tr, id). To cover their set we must add **it, de, tr** (P7-T03), reaching **11** total — not 9 or 10. `pt-PT` is European Portuguese; their `pt` is Brazilian and is out of scope unless requested.
5. **Engine pin has six values, not five** (`ENGINE_TAG`, `ENGINE_SOURCE`, `ENGINE_COMMIT`, `ENGINE_REPO_COMMIT`, `ENGINE_APK_SHA256`, `ENGINE_SO_SHA256`). Current pins `1a4e082e…` / `58dc5f88…` / `90785c4`; shipped engine is `b67a636a…` → P0-T01.
6. **U6 partially resolved:** `runtime/gpu/vulkan/ffx/guest_output_ffx_fsr_rcas_ps.h` exists and `runtime/gpu/vulkan/upscaler.cpp` reads `PES17_UPSCALER`. A standalone CAS toggle may be a rename of FSR's RCAS pass rather than new work — to confirm in P2-T02, and not to be advertised as CAS until confirmed.
7. **Gradle file is `android/app/build.gradle.kts` (Kotlin DSL), not `build.gradle`.** `BuildConfig.PES_XEX_SHA256` is consumed at `MainActivity.kt:486` and `InstallActivity.kt:503`; P0-T02/P10-T01 must name `build.gradle.kts` accurately.
8. No contradictions found in: architecture vs. objective (competitor engine approach + their app experience + our touch system + PES 2017 1.00), the preservation contract vs. the touch call graph, or the licensing position.

---

## 8. Open questions (unresolved, carried forward)

| # | Question | Blocks | Resolution |
|---|---|---|---|
| U1 | Any dynamic execution path in the competitor binary | nothing (confirmation only) | `readelf`/`strings` on their `libmain100.so` |
| U2 | Their kernel-import coverage | nothing | not actionable |
| U3 | Their shader path / pipeline-cache design | nothing | not needed unless a stutter survives P9 |
| U4 | Which engine/APK produced "7 fps", and on which screen | P0-T03/T04, P3 defaults | G95 evidence list §9 below |
| U5 | G95's real GPU identity (G76 MC4 vs G57/G52) | P3 profile row | `nativeProbeGpu()` output |
| U6 | Standalone CAS vs. FSR RCAS | P2-T02 wording | confirm in `upscaler.cpp` |
| U7 | PowerVR/Xclipse real behaviour | two profile rows | hardware needed |
| U8 | Competitor's exact launcher visuals | polish only | view public footage; reproduce structure, not assets |
| U9 | Whether their profiles are data or code | nothing | not actionable |

---

## 9. G95 evidence required before P0 can produce a baseline

1. `game.log` for the 7 fps run (engine tag/commit/`ENGINE_SO_SHA256`, `gpu:`, `fstats:`, `pinning:`, `affinity:`, `PES17_MALI_STATUS`) + matching `logcat`.
2. Exact APK (versionName/versionCode + SHA-256) and `lib/arm64-v8a/libpes17.so` SHA-256.
3. Whether the measurement was menu, pre-match, in-match, replay or cutscene, and the settings in force.
4. Device model + `nativeProbeGpu()` fields (`gpuVendorId`, `gpuDeviceId`, `gpuDriverVersion`, `gpuVulkanApi`, `gpuProbeName`).
5. Performance and thermal logs (`dumpsys thermalservice`, battery temperature before/after, `fps.sh`/`match_fps.sh` output, duration).

Until all five exist, the 7 fps figure is recorded as an **unattributed user report**, not a benchmark.

---

## 10. Session protocol

**Start of session**
1. Read this file fully.
2. `git rev-parse --abbrev-ref HEAD` and `git rev-parse --short HEAD`; compare with §1. If they differ, find out why before doing anything.
3. `git status --porcelain`; a dirty tree that does not match §1 (or the last session's closing note) is a stop-and-report condition.
4. Open `docs/IMPLEMENTATION_TASKS.md` at the task named in §1 (or the last "next task" in §11).
5. Reconcile: does the repository actually contain that task's deliverables? Check files, not memory. If the tracker says done but the files are absent, mark the task **not done** and note the discrepancy.
6. Verify prerequisites of the next task are genuinely complete.
7. Resume only from the first incomplete task.

**During a session**
- One task per commit-sized change. Do not bundle a move with a behaviour change.
- Run the task's own tests/acceptance checks, not a broader suite.
- If a task cannot be completed as written, stop and record why in §11 rather than improvising around a frozen file.

**End of session**
1. Update §1 (phase/task/next), §3 (phase state), §4 (completed + evidence), §5 (blocked), §11 (session log).
2. Record the commit hash(es) produced, or "no commit".
3. Record build/test results actually observed, including failures.
4. Write the next task ID and the first concrete step for it.
5. Never mark a task complete without its evidence recorded.

---

## 11. Session log

### 2026-12-08 — planning final review and commit
- Final technical review of all three planning documents against the repository.
- Verified JNI 51 (grep 52 incl. `#define`), Kotlin 46, input block 14 (11 touch + 3 gamepad), test files 58, locales 8 (target 11 via it/de/tr), engine pin six values, BuildConfig lines 486/503, upscaler FSR/RCAS.
- Corrected Gradle file path note to `build.gradle.kts`.
- Set project state to `PLAN_READY — AWAITING_USER_IMPLEMENTATION_APPROVAL`.
- Staged, committed and pushed only the three planning documents; no source/build change.
- No task executed; P0 remains blocked on owner approval + G95 evidence.

### 2026-12-08 — planning session
- No code, build, commit or push. No task executed.
- Produced `docs/IMPLEMENTATION_HANDOFF.md` (19 sections, corrected), `docs/IMPLEMENTATION_TASKS.md` (41 tasks, P0–P11), and this tracker.
- Validation findings recorded in §7; eight corrections applied to the plan.
- Owner approval: **not given**. Next action stays blocked on approval.
- Next task when approved: **P0-T01** — obtain the shipped APK and its `lib/arm64-v8a/libpes17.so`, compute both SHA-256 values, and update the six pinned values in `tools/engine_pin.sh`, then verify with `tools/fetch_engine.sh` in a scratch directory.
