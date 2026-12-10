# A1 — Main-menu parity: `PES2017-tfix11-halfstep.apk` → this tree

**Task:** A1 of Revision 8.1, Phase 1. Documentation only; no engine build.

**Reference:** `PES2017-tfix11-halfstep.apk`, 58,744,771 B, SHA-256
`5933d3a1a797eb5c696d791ac9a45545641324d77022e489430071a8a6122ef2`.
Retrieved again from the owner's Dropbox link on 2026-12-10 and verified: the
hash matches the release recorded in `tools/engine_pin.sh` and in
`docs/IMPLEMENTATION_PROGRESS.md` (§P0-T01).

**Why the tree is the evidence.** That APK is byte-identical to the build at
commit `b11aaab` (the repository's own recorded reproduction). Its
`res/layout/activity_main.xml`, `res/layout-port/activity_main.xml`,
`AndroidManifest.xml` and launcher code are therefore read from
`git show b11aaab:...`, not guessed from a screenshot. The pixels were not
compared: no display exists in this workspace, so visual parity stays
**not device-verified**.

## 1. Menu parity table

| Menu row | Old behaviour (`tfix11`) | This tree before A2 | Decision |
|---|---|---|---|
| KICK OFF | Installed check, then start; folder/ISO path when nothing is installed; quit guard 700 ms | Same code, same rules (`GameLocator`, `PreRunActions`) | Keep old |
| SELECT FOLDER | System folder picker, all-files access flow, disc-hash check, "use anyway" | Same | Keep old |
| INSTALL | Opens `InstallActivity`; source chooser when several images are visible | Same | Keep old (U21: installed screen is out of scope and unchanged) |
| SETTINGS | Opens `SettingsActivity` | Same | Keep old |
| GRAPHICS DRIVER | Opens `DriverActivity` | Same | Keep old |
| VIEW LOG | Summary, whole log, EXPORT REPORT | Same, moved to `LogUi` and shared with the shell | Keep old |
| CHECK UPDATES | Manual check always answers; start-up check only when newer | Same, moved to `UpdateUi` | Keep old |
| LANGUAGE | `LanguagePicker` over `Localization.TAGS` | Same list, now ten languages | Keep, minus Indonesian (A16) |
| PATCHES | Opens `PatchesActivity` | Same | Keep old |
| DARK MODE | Toggle saves the choice and rebuilds the screen | Same | Keep old |
| QUIT | `finishAndRemoveTask()` | Same | Keep old |
| Direct-launch row | Inline switch pinned under the list, whole row tappable | Same | Keep old |
| GitHub row | Opens the repository named by the Git remote | Same | Keep old |
| Hero art, scrim, wordmark, ticker | `launcher_players`, `bg_scrim_left`, `launcher_logo`, marquee footer | Same drawables and layout | Keep old |
| Detail panel | One panel: `detail_title` + `detail_text` + `status` | Same | Keep; A15 adds a second panel |
| Cursor / selected row | Ring, band, gold text, row animation | Same `select()` code | Keep old |
| INSTALL row when the game is installed | Hidden | Hidden | Keep old |
| Update check on start | Silent unless newer | Same | Keep old |

**Layout comparison.** `activity_main.xml` in this tree has the same widget ids
in the same order as `b11aaab`'s copy: `play`, `select_folder`, `install`,
`settings`, `driver`, `log`, `entry_updates`, `entry_language`, `patches`,
`entry_dark_mode`, `entry_quit`, `direct_launch_row`, `github_link_row`,
`detail_title`, `detail_text`, `status`, `footer`, `version_tag`, `hero_art`.
The `layout-port` copy matches too. A3 inserts four rows after SETTINGS; that is
the only intended structural change.

## 2. Manifest difference

| | `tfix11` (`b11aaab`) | Tree before A2 |
|---|---|---|
| LAUNCHER filter | `.MainActivity` (only) | `.HomeActivity` (only) |
| `.MainActivity` orientation | `sensorLandscape` (manifest value 13) | `fullUser` |
| `.HomeActivity` | absent | `fullUser`, LAUNCHER, exported |
| `.MainActivity` exported | `true` | `true` |

A2 restores both: the filter and `sensorLandscape` go back to `.MainActivity`,
and `.HomeActivity` loses the filter. U10 is decided as **park the shell**: it
stays declared, `exported=false`, and no menu row opens it. U23 is decided as
**leave `layout-port/activity_main.xml` in place**: a landscape-locked activity
never inflates it, and deleting it would remove the portrait inflate target used
by `BuiltinLayoutTest`/layout audits.

## 3. Appearance checklist (for A2 and the owner's side-by-side run)

Not verifiable here; this is the list the device run should use.

- **Colours:** page background `?attr/pesPage`; selected band
  `bg_entry_selected`; selected text `@color/pes_gold`; muted text
  `?attr/pesMuted`; detail panel `bg_panel` with `bg_panel_title`; ticker
  `bg_ticker` with `?attr/pesTickerText`.
- **Type:** menu entries `19sp` / `sans-serif-condensed` italic, uppercase;
  panel title `14sp` bold italic condensed uppercase; body `11sp`; footer
  `12sp` condensed; version tag `9sp`.
- **Sizes and margins:** hero art `fitEnd` with a 26 dp bottom margin; 40 dp
  scrim on its left edge; list column weight 1, detail column weight 0.9 with
  96 dp end margin; row minimum height from `MenuEntry`; 16 dp page padding.
- **Variants:** landscape only (both directions). The `layout-port` variant is
  retained but unreachable.
- **Row states:** idle = transparent background, no cursor drawable; selected =
  ring at the start, band background, gold text; disabled = the platform's
  disabled alpha (KICK OFF only when the library failed to load).
- **Detail panel:** title strip, up to six lines of body, then the status band;
  the ticker scrolls only while the footer is selected.

## 4. A2/A3 state after this pass

- The filter and `sensorLandscape` are back on `.MainActivity`.
- IMAGE, GPU, CONTROLS and HUD are rows after SETTINGS and open the existing
  activities; no page is copied and no BACKGROUND row exists (A14).
- The shell is parked: declared, not exported, no entry.
- The BACKGROUND tab is removed from the shell (A14, U22: code kept parked).
- Indonesian is gone (A16).
- Tests: `MainMenuReachabilityTest`, `LanguageSupportTest`.
