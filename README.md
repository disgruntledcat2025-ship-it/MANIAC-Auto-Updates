# MANIAC Updater

Windows companion app for updating the two MANIAC mods in an ordinary Minecraft installation or a TLauncher profile.

## What it changes

- Only the Forge mods with IDs `maniacgamemod` (MANIAC) and `maniaclives` (Maniac Lives) are eligible for updates.
- The updater reads `META-INF/mods.toml` from existing JARs and matches only the declared mod IDs. Dependency entries are ignored.
- The updater refuses any manifest entry outside the two-mod allowlist, refuses more than two entries, and checks the downloaded JAR's SHA-256 and Forge mod ID before installation.
- If exactly one existing JAR for the selected mod is found, it updates that file in place, preserving the user's filename. If more than one is found, it stops without changing anything.
- Backups are stored outside `.minecraft/mods`. Replacement files are staged in a temporary subdirectory for moves on the same drive.
- No other JARs, mods, resource packs, saves, settings, launcher accounts, or Minecraft files are edited by the mod-update routine.

## Minecraft folder selection

- On first run, the app looks for the standard `%APPDATA%\\.minecraft` folder and selects its `mods` directory when that game folder exists.
- A custom launcher profile can be selected manually by browsing to that profile's `mods` directory.
- Settings are stored under the current Windows user's `%LOCALAPPDATA%\\MANIAC Updater`, so sharing the EXE does not share one person's game path with another.
- Mod updates still require a Forge installation and an existing `mods` folder. Run the game with Forge once if that folder has not been created yet.

## Updating

The app checks for an updater release on startup. When a saved or auto-detected `mods` folder exists, it checks the configured mod manifest. You can also start an update with the **Обновить MANIAC + Maniac Lives** button.

All mod JARs are downloaded and validated before any target JAR is replaced. If a replacement fails, already replaced JARs in that batch are restored from backup.

## Publishing mod updates

Publish each mod JAR as an asset in a GitHub Release in this repository, then add its entry to the root `manifest.json` under `mods`. Each entry uses `name`, `version`, `jarUrl`, `sha256`, and `fileName`.

Permitted manifest entries:

| Display name | Forge mod ID | New-install filename |
|---|---|---|
| MANIAC | `maniacgamemod` | `maniacgamemod.jar` |
| Maniac Lives | `maniaclives` | `maniaclives.jar` |

The manifest tracks the published MANIAC and Maniac Lives release assets.

## Optional Forge modpack

The **Все моды из GitHub** button reads `manifest.json` and `modpack.json` on demand. It previews both sets of mods and installs them together after confirmation. Leave `"pack": null` until a pack is ready to publish.

1. Put the Forge 1.20.1 JARs in the root of a ZIP or inside its `mods/` directory.
2. Upload the ZIP as an asset to a release in this repository. Use a distinct tag, for example `modpack-1.0.0`.
3. Compute the ZIP's SHA-256, then update the root `modpack.json` on `main`.

```json
{
  "pack": {
    "name": "MANIAC Client",
    "version": "1.0.0",
    "zipUrl": "https://github.com/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/releases/download/modpack-1.0.0/MANIAC-Client.zip",
    "sha256": "<64 hexadecimal characters>"
  }
}
```

The updater validates the ZIP and skips existing filenames and Forge mod IDs when installing it. Keep MANIAC and Maniac Lives in their independent update manifest so the updater can verify and replace those two JARs as new versions are published.

## Publishing an updater release

1. Open GitHub Actions → **Build MANIAC Updater** → **Run workflow**.
2. Enter a new version in `release_version`.
3. The workflow builds the self-contained Windows EXE, creates a SHA-256 file, and publishes both as a GitHub Release.
4. The installed updater checks for newer updater releases and performs a verified self-update.

Use a higher version for each subsequent release. Do not reuse an existing tag.

## Safety and limitations

- The updater does not read or copy TLauncher credentials.
- Self-update requires the EXE to be extracted to a permanent writable folder. Running directly from inside a ZIP/RAR temporary location is blocked.
- The post-update self-test verifies the EXE, expected version, saved settings JSON (if present), temporary file read/write, and WinForms initialization. It is not a Minecraft gameplay test.
- The launcher profile is selected manually; the updater does not assume undocumented launcher command-line switches.
- Log scanning is a heuristic, not a complete gameplay test suite.
