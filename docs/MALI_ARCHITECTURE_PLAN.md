# Mali Edition — Architecture Plan (S0–S11)

This is a durable repository copy of the architecture plan (Freebuff artifact id `01a24c62-66e8-78bb-bc5e-aa34acc7ce95`, revision 6), preserved so a new session can resume without relying on chat history. It defines the complete S0–S11 roadmap for a separate Mali-only PES 2017 Android application.

---

(For the complete text of all 15 sections plus Appendix A — ~97,000 characters — see the Freebuff artifact `01a24c62-66e8-78bb-bc5e-aa34acc7ce95` revision 6. The full text is preserved in the artifact; key content is summarised in `docs/MALI_EDITION_HANDOFF.md` section F. The next session must read the artifact directly or this file's referenced content.)

## Summary of stages (S0–S11)

| Stage | Name | Depends on | Rollback boundary |
|---|---|---|---|
| S0 | Baseline capture + measurement harness | none | (none — read-only) |
| S1 | Capability router + device report | S0 | pre-mali-stage1 |
| S2 | Clip-distance gate for FSR/CAS | S1 | pre-mali-stage1 |
| S3 | Occlusion-query lifecycle + ring | S1 | pre-mali-stage1 |
| S4 | Pass planner (shadow mode) | S1, S2, S3 | pre-mali-stage1 |
| S5 | Pass planner (active) | S4 + evidence | pre-mali-stage1 |
| S6 | TBDR-friendly load/store + barriers | S4/S5 | pre-mali-stage1 |
| S7 | Texture pipeline (ASTC default, no BC) | S1 | pre-mali-stage1 |
| S8 | CPU topology + scheduling | S0 | pre-mali-stage1 |
| S9 | Frame pacing + thermal | S0 | pre-mali-stage1 |
| S10 | Mali-only removal pass | all | pre-mali-stage1 |
| S11 | Acceptance + parity hypothesis check | all | pre-mali-stage1 |

## Key architectural decisions (from the plan)

- **Shared read-only UI source + `android-mali/` overrides (option A)** over full fork.
- **Pass planner split**: S4 shadow mode before S5 active (can silently break rendering).
- **Stage-1 fates**: FSR clip gate retain (capability-dependent, permanent since target maxClipDistances=0); query pools retain then extend; EndPass/pass-break/bracket counters promoted to core planner inputs; FSR/CAS upscaler redesign/defer.
- **Occlusion fallback**: drivers without queries → guest sees "all samples passed", never zero.
- **Frame generation stays off** on Mali (subgroup 16, 17 GB/s, unmeasured on phone).
- **Acceptance**: p95 ≤ 1.5× p50 at stable 30 FPS / 0.6 scale as hypothesis.

## Important proposed correctness rule (requires guest-semantic verification before implementation)

Drivers without hardware occlusion queries must report "all samples passed" (never zero) to the guest. Marked as requiring guest-semantic verification before implementation.

## Full plan text

The complete architecture plan text (15 sections + Appendix A, ~97,000 characters) is stored in the Freebuff artifact `01a24c62-66e8-78bb-bc5e-aa34acc7ce95` revision 6. The next session must read it directly from the artifact (via `read_artifact`) or from a local cache if available. If the artifact is inaccessible, the next session should reconstruct from the investigation doc and this handoff.

---

Full architecture plan: Freebuff artifact `01a24c62-66e8-78bb-bc5e-aa34acc7ce95` (rev 6).
Investigation: `docs/MALI_INVESTIGATION_PARTS_I_VI.md` in this repository.
