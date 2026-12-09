# PES 2017 Android — Project Handover

The repository's permanent handover is [PROJECT_HANDOFF.md](PROJECT_HANDOFF.md).
This file exists only because a task named "PROJECT_HANDOVER.md"; it is a
pointer and holds no history of its own.

The graphics and thermal work is the last four sections of that file:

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

The plan itself is
[docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md](docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md),
revised in place: subsection 2.1 (scale path), 3.1 (required behaviour and the
evidence that would settle the black scene), the resolution matrix, and the
retirement byte cap, and part 4 of the plan (the installation-screen redesign:
landscape lock, the screenshot's single-column stack in a 640 dp column with an
informational rail, the outlined blue button system, A1-A18).
