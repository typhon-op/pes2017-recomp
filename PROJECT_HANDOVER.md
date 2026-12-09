# PES 2017 Android — Project Handover

The repository's permanent handover is [PROJECT_HANDOFF.md](PROJECT_HANDOFF.md).
This file exists only because a task named "PROJECT_HANDOVER.md"; it is a
pointer and holds no history of its own.

The graphics and thermal work is the last six sections of that file:

1. "Temperature Limit (2026-12-09)" — the setting, the sensor order, the policy,
   the first audit.
2. "Temperature Limit, part 2 (2026-12-09)" — why a scene-scale move costs a
   full `vkDeviceWaitIdle`, the four ways to retire render targets, the
   recommended deferred scheme.
3. "Part 3 (2026-12-09)" — the exact competitor APK and its settings, the
   resolution and FPS comparison, the black-texture investigation, shadows,
   drivers, the landscape dashboard.
4. "Part 4 (2026-12-09, round 2)" — the verified scale path, the corrected
   black-texture ranking, the revised retirement limits and proof obligations,
   the reordered implementation.
5. "Part 5 (2026-12-09, round 3, refined in round 4)" — the first-launch
   installation screen: a landscape redesign built on the owner's screenshot
   (white page, pale cards, outlined blue offset-shadow buttons), planned only,
   with the preservation contract for all ten existing installation functions.
6. "Part 6 (2026-12-09, round 5)" — the six open installer items decided (accent
   blue, italic labels, the rail, Dark Mode, icons, contrast), and the twelve-phase
   implementation roadmap with dependencies, evidence gates and the critical path.

The plan itself is
[docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md](docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md),
revised in place. It now holds:

- subsection 2.1 (scale path), 3.1 (required behaviour and the evidence that
  would settle the black scene), the resolution matrix, the retirement byte cap;
- part 4 (the installation-screen redesign: landscape lock, the screenshot's
  single-column stack in a 640 dp column with an informational rail, the outlined
  blue button system, A1-A18);
- part 5 (this round): the U1-U6 decisions with their computed contrast table,
  the phase map P0-P11, the requirement coverage table, and the list of eight
  blockers.

No implementation has started. The first real work is a device baseline (P0)
and the installer/dashboard track, which needs no engine change.
