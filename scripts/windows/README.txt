Nexus Player (Windows) @VER@ - TEST RELEASE: built by GitHub Actions; not yet run on Windows by the developer unless WINDOWS_TEST.md says so.

Install: run Nexus-Player-Setup-@VER@.exe, or unzip the portable zip anywhere and run nexus-player.exe.
Needs the Microsoft Edge WebView2 Runtime (Windows 11: preinstalled; Windows 10: https://developer.microsoft.com/microsoft-edge/webview2/).
Not code-signed: SmartScreen and the admin prompt will show an unknown publisher.

FIRST: Settings -> Diagnostics -> "Run self-test" (about 5 s) and send the output.
Diagnostics: Settings -> Diagnostics -> Logging ON, reproduce, then "Export diagnostic package" (saved to Downloads, full path shown; "Open folder" opens it).
Test plan: WINDOWS_TEST.md. Build notes: WINDOWS.md.

Bundled third-party binaries (see THIRD_PARTY_LICENSES.md):
 - libmpv-2.dll: mpv-dev-x86_64-20261108-git-55d3feb45c (SourceForge mpv-player-windows, GPL-3.0+ build; archive sha256
   7c147cb7ceaba717414e782ef4398de728f679db6e86daaa8aeb175670cb7994). Upstream https://github.com/mpv-player/mpv ;
   build recipe https://github.com/shinchiro/mpv-winbuild-cmake. Provenance not independently verified.
 - WebView2Loader.dll: version 1.0.3800.47 (crate webview2-com-sys 0.39.1); licence: WEBVIEW2_LICENSE.txt.
Nexus Player is GPL-3.0-or-later (LICENSE); source: https://github.com/Fitzy1590/Nexus-player
