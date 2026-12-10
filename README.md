# MANIAC Auto Updates

Windows companion app for updating and checking a dedicated MANIAC test instance in TLauncher.

## Current MVP
- Select the **test instance** mods folder and game directory.
- Fetch `manifest.json` from this repository.
- Download the MANIAC JAR over HTTPS and verify SHA-256 before installation.
- Back up existing MANIAC-named JARs before replacing them.
- Open TLauncher and inspect `logs/latest.log` for ERROR/FATAL/Exception lines.
- GitHub Actions builds a self-contained Windows x64 executable.

## Safety
The app only writes to the mods directory explicitly selected by the user. Select the MANIAC TEST profile's directory, not your regular Minecraft directory. It does not read or copy launcher credentials.

## Manifest
Create `manifest.json` in the repository root when a real MANIAC release JAR is available. See `manifest.example.json` for the format.

## Build
GitHub Actions builds on every push to `main`. Download the `MANIAC-Updater-win-x64` artifact from the workflow run.

## Limitations
This MVP does not automatically launch a specific TLauncher profile because a supported command-line profile selector has not yet been verified. It opens TLauncher for manual profile selection. Log scanning is a heuristic, not a full gameplay test suite.