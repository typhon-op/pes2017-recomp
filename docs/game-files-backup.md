# Backing up the game files

Settings > Game files > **BACK UP GAME FILES…** copies the game folder the app
is using into a folder of the player's choosing, through Android's own folder
picker. It exists because a patch that rewrites the game folder in place (a kit
pack, a stadium pack, `docs/PORTING.md`) can leave a player wanting the files
they had, and because moving a phone's game folder to a card should not need a
computer.

## What it does

1. Reads `Prefs.gameDirectory`; with no folder chosen the page says so instead
   of opening the picker.
2. Opens the system folder picker (`ACTION_OPEN_DOCUMENT_TREE`).
3. Creates one folder inside the chosen one:
   `PES2017_GameFiles_Backup_YYYY-MM-DD_HH-MM` (`GameFilesBackup.folderName`).
4. Copies the game folder's contents into it: the same file names, the same
   subdirectories, the same bytes. Empty folders are recreated too, so the
   backup is the folder rather than the files that happened to be non-empty.
5. Reports progress while it runs, and a completion, cancellation or failure
   message with the folder's name and the file count.

## What it guarantees

- **It is a backup, not a move.** The game folder is only read. Nothing is
  renamed, written, deleted or "forgotten" -- `FORGET THE GAME FOLDER`, the
  button directly above it, is the one that changes what the app uses.
- **Nothing is written before the whole folder has been read.** `plan()` walks
  the tree first and fails, naming the file, if one cannot be read. A backup
  that silently skipped a pack would look complete and not be.
- **Memory does not follow file size.** `copy()` streams 256 KiB at a time, so
  the 2 GiB of packs a full install can hold costs no more than a small file.
- **Cancelling stops within a buffer**, and the page says that the files
  already copied stay where they are. The game folder is untouched either way.
- **Links are not followed.** `Files.walkFileTree` does not follow symbolic
  links, so a link out of the folder (or back into it) cannot escape the backup
  or loop it.

## Where it lives

| Piece | File |
|---|---|
| Naming, walking, streaming copy | `android/app/src/main/java/com/pes2017/recomp/GameFilesBackup.kt` |
| Writing through the tree URI | `android/app/src/main/java/com/pes2017/recomp/GameFilesTreeSink.kt` |
| The button, picker and progress dialog | `SettingsActivity.startGameBackup` |
| Tests (host, no device) | `android/app/src/test/java/com/pes2017/recomp/GameFilesBackupTest.kt` |

The copy is deliberately split: `GameFilesBackup` has no Android types in it, so
traversal, copy integrity, cancellation and the unreadable-file refusal are
checked by the JVM tests; only the `DocumentsContract` calls in
`GameFilesTreeSink` need a device. There is no free-space pre-flight: a tree URI
does not report the free space of the volume behind it, so an out-of-space
failure arrives from the provider and is reported with the file it happened on.
