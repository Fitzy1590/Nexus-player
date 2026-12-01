# Releasing the Windows build (and how the in-app updater finds it)

The Windows app checks `https://api.github.com/repos/Fitzy1590/Nexus-player/releases` (12 h throttle at startup, manual check in Settings → Updates) for an asset named exactly `Nexus-Player-Setup-X.Y.Z.exe` whose X.Y.Z is higher than the running version. It downloads it from this repository's release URL, verifies the SHA-256 that GitHub publishes for the asset (`digest`), and only then runs it silently (`/S`, admin prompt) and restarts. Releases without a digest are never installed. Portable copies download and verify only.

Publish (needs a GitHub account with release rights; the in-session tools cannot create releases):
1. Bump `src-tauri/Cargo.toml` and `src-tauri/tauri.conf.json` to X.Y.Z; build (`WINDOWS.md`), stage, run `makensis` (`scripts/windows-installer.nsi`, update its `VER`).
2. Create a release tagged **`win-vX.Y.Z`** (not `v*`: that pattern triggers the Android workflow) and mark it **pre-release**: Android's updater uses `releases/latest`, which ignores pre-releases, so it keeps seeing the Android APK.
3. Upload `Nexus-Player-Setup-X.Y.Z.exe` (and the portable zip). GitHub computes the digest on upload.

Android: the app already has its own updater (`app/.../update/Updater.kt`: `releases/latest`, `vX.Y.Z` tag + `.apk`, digest check, PackageInstaller). No change is needed as long as Windows releases stay pre-releases.

Limits: the installer is not code-signed (SmartScreen/UAC show an unknown publisher); the updater trusts GitHub's TLS and digest, not a signature.
