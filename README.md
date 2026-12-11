# MANIAC Auto Updates

Windows companion app for maintaining a dedicated MANIAC test instance in TLauncher.

## Current features
- Select the test instance mods folder and game directory.
- Protect the regular `.minecraft` folder from modifications.
- Download every mod listed in `manifest.json`, verify all SHA-256 hashes before replacing any JAR, create backups, and install the batch as one update. If a replacement fails, files already replaced in that batch are rolled back.
- Inspect the test instance `logs/latest.log` for ERROR/FATAL/Exception lines.
- Check GitHub Releases for a newer MANIAC Updater version on startup or manually; verified updater releases are installed automatically and rolled back if the post-update self-test fails.
- Download the new updater EXE and its SHA-256 checksum, verify the file, replace the current EXE after the app exits, restart, and run a post-update self-test.
- Automatically check and install a published MANIAC mod update on startup when a saved dedicated test-profile `mods` folder exists. The exact installed JAR is hash-checked first; a matching build is left untouched. Replacements are backed up.

## Publishing an updater release
1. Open GitHub Actions → **Build MANIAC Updater** → **Run workflow**.
2. Enter a new version such as `1.0.1` in `release_version`.
3. The workflow builds the self-contained Windows EXE, creates a SHA-256 file, and publishes both as a GitHub Release.
4. Running MANIAC Updater will then detect that release and offer an in-app update.

Use a higher version for each subsequent release. Do not reuse an existing tag.

## Publishing mod updates
Publish each mod JAR as a GitHub Release, then list every JAR in the root `manifest.json` under `mods`. Each entry uses `name`, `version`, `jarUrl`, `sha256`, and `fileName`. The updater downloads and validates the complete list first, then installs it in one batch. The previous single-mod manifest format remains supported for compatibility.

## Safety and limitations
- The updater does not read or copy TLauncher credentials.
- Self-update requires the EXE to be extracted to a permanent writable folder. Running directly from inside a ZIP/RAR temporary location is blocked.
- Update duration depends on internet speed and the file size; it is not guaranteed to take exactly 10 seconds.
- The post-update self-test verifies the EXE, expected version, saved settings JSON (if present), temporary file read/write, and that the WinForms window can initialize. It is not a Minecraft gameplay test.
- The TLauncher profile is still selected manually. The updater does not assume undocumented launcher command-line switches.
- Log scanning is a heuristic, not a complete gameplay test suite.
