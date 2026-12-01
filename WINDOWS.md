# Building Nexus Player (Windows)

1. Install Rust (MSVC), WebView2 runtime, and Tauri 2 prerequisites.
2. Put a 64-bit `libmpv-2.dll` next to `nexus-player.exe` (not bundled; check its licence).
3. `cd src-tauri && cargo test` (platform-neutral logic) then `cargo build --release`.
4. Run, press **Playlist** / **Settings**, paste a path, URL or magnet, press Enter.

Cross-check from Linux: `cargo check --target x86_64-pc-windows-gnu` (needs `gcc-mingw-w64-x86-64`).
Hotkeys are saved to the app config dir as `hotkeys.json`; torrents download to the app cache dir and are deleted when removed from the playlist.

## Installer (NSIS)
`scripts/windows-installer.nsi` builds `Nexus-Player-Setup-<ver>.exe` with `makensis` (works on Linux: `apt install nsis`). Stage `nexus-player.exe` (stripped), `libmpv-2.dll`, `WebView2Loader.dll`, licences, `README.txt`, `WINDOWS_TEST.md` and `SHA256SUMS.txt` in `../nexus-player-windows-<ver>/` relative to the script, then run `makensis scripts/windows-installer.nsi` from a directory where that relative path resolves (the script was built from `temp/installer/`). It checks for the WebView2 runtime, installs to Program Files, adds Start Menu shortcuts (including `--separate-video`) and an uninstaller that leaves user data in place.
